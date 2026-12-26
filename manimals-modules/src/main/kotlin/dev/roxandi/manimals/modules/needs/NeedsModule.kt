package dev.roxandi.manimals.modules.needs

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.NeedType
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.modules.needs.config.NeedsSettings
import dev.roxandi.manimals.modules.needs.config.needsSettings
import dev.roxandi.manimals.modules.needs.domain.DefaultDecay
import dev.roxandi.manimals.modules.needs.domain.FULL_SATISFACTION
import dev.roxandi.manimals.modules.needs.domain.NeedDecay
import dev.roxandi.manimals.modules.needs.domain.NeedIds
import dev.roxandi.manimals.modules.needs.domain.NeedStatus
import dev.roxandi.manimals.modules.needs.domain.NeedThresholds
import dev.roxandi.manimals.modules.needs.domain.Starvation
import dev.roxandi.manimals.modules.needs.domain.Thresholds
import dev.roxandi.manimals.modules.settings
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

private const val STARVATION = "starvation"
private const val DEHYDRATION = "dehydration"
private val HUNGER = NamespacedId.of(NeedIds.HUNGER)
private val THIRST = NamespacedId.of(NeedIds.THIRST)

/**
 * Food, water, energy, company and comfort (R-NEED-01…09). The module only computes: the values live in the data of
 * the animal and are changed through [AnimalControl], so a reload keeps them, and the behavior reads them with
 * `need(x)`. The multipliers of activity and the preset are applied once per turn (R-PRE-01), so a catch-up over
 * many ticks gives the same values as the ticks it replaces (R-SIM-06).
 */
@Suppress("TooManyFunctions")
public class NeedsModule(
    private val services: MAnimals,
    private val dataFolder: Path? = null,
    private val log: (String) -> Unit = {},
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("needs")

    @Volatile
    private var settings: NeedsSettings = NeedsSettings()

    // Fractional damage belongs to one active binding.
    private val pendingDamage = ConcurrentHashMap<UUID, Double>()

    // Which thresholds an animal already reported; nothing is stored, so after a restart an animal that is below a
    // threshold counts as already reported (R-NEED-08).
    private val statuses = ConcurrentHashMap<UUID, MutableMap<NamespacedId, NeedStatus>>()

    override fun onForget(animal: Animal) = onDematerialize(animal)

    override fun onDematerialize(animal: Animal) {
        pendingDamage.remove(animal.id)
        statuses.remove(animal.id)
    }

    override fun onDisable() {
        pendingDamage.clear()
        statuses.clear()
    }

    override fun onLoad(registries: Registries) {
        NeedIds.ALL.forEach { need -> registries.needs.register(Type(NamespacedId.of(need))) }
        registries.guiTabs.register(StateTab(services))
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        readSettings(snapshot)
    }

    override fun onReload(snapshot: ContentSnapshot) {
        readSettings(snapshot)
    }

    override fun onSimulate(turn: SimulationTurn) {
        val species = services.species().get(turn.animal.species) ?: return
        if (species.needs.isEmpty()) return
        val control = services.control()
        val stored = control.needs(turn.animal)
        val rules = settings
        val next = LinkedHashMap<NamespacedId, Double>(species.needs.size)
        val status = statuses.getOrPut(turn.animal.id) { ConcurrentHashMap() }
        var hungryTicks = 0.0
        var thirstyTicks = 0.0
        species.needs.forEach { (need, spec) ->
            val old = stored[need] ?: FULL_SATISFACTION
            val baseDecay = spec.decay ?: DefaultDecay.perTick(need.path) ?: 0.0
            val decay = baseDecay * pregnancyFactor(need, turn.animal)
            // R-BRG-02: the multiplier of the season of the world now; 1 when there is no provider or no entry.
            val season = turn.season?.let { spec.seasons[it] } ?: 1.0
            val factors = rules.factors(turn.speed, season)
            val value = NeedDecay.step(old, decay, turn.elapsed, factors)
            when (need) {
                HUNGER -> hungryTicks = NeedDecay.emptyTicks(old, decay * factors.total, turn.elapsed)
                THIRST -> thirstyTicks = NeedDecay.emptyTicks(old, decay * factors.total, turn.elapsed)
            }
            next[need] = value
            // The events go down only, and repeat after the need rose above the threshold plus the hysteresis.
            val thresholds = NeedThresholds(spec.low, spec.critical)
            val before = status[need] ?: Thresholds.initial(old, thresholds)
            val crossing = Thresholds.cross(before, value, thresholds, rules.hysteresis)
            status[need] = crossing.status
            if (crossing.sentLow) control.emit(turn.animal, "need_low", mapOf("need" to need.path))
            if (crossing.sentCritical) control.emit(turn.animal, "need_critical", mapOf("need" to need.path))
        }
        control.setNeeds(turn.animal, next)
        val losses = Starvation.losses(control.weight(turn.animal), hungryTicks, thirstyTicks, rules.weight)
        control.setWeight(turn.animal, losses.weight)
        hurt(turn.animal, control, losses.damage, dehydrated = thirstyTicks > 0)
    }

    private fun pregnancyFactor(
        need: NamespacedId,
        animal: Animal,
    ): Double = if (need.path == NeedIds.HUNGER) services.reproduction()?.hungerMultiplier(animal) ?: 1.0 else 1.0

    // Apply one hit per turn: a second hit in the same tick could be ignored during damage immunity.
    private fun hurt(
        animal: Animal,
        control: AnimalControl,
        damage: Double,
        dehydrated: Boolean,
    ) {
        if (damage <= 0.0) return
        val pending = (pendingDamage[animal.id] ?: 0.0) + damage
        val whole = floor(pending)
        pendingDamage[animal.id] = pending - whole
        if (whole > 0) control.damage(animal, whole, if (dehydrated) DEHYDRATION else STARVATION)
    }

    private fun readSettings(snapshot: ContentSnapshot) {
        val root = snapshot.settings(dataFolder)
        settings = needsSettings(root, ::preset, log)
    }

    // The presets of the server come first, the ones in the jar of the plugin after them.
    private fun preset(id: String): String? = text("presets/$id.yml") ?: resource("/presets/$id.yml")

    private fun text(name: String): String? {
        val file = dataFolder?.resolve(name) ?: return null
        return if (Files.isRegularFile(file)) Files.readString(file) else null
    }

    private fun resource(name: String): String? =
        javaClass.getResourceAsStream(name)?.bufferedReader()?.use { it.readText() }

    private class Type(
        override val id: NamespacedId,
    ) : NeedType
}
