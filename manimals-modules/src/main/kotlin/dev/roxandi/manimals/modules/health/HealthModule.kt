package dev.roxandi.manimals.modules.health

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContagionSpec
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.DiseaseSpec
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.engine.config.TimeUnit
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.health.domain.contagiousChance
import dev.roxandi.manimals.modules.health.domain.cureChance
import dev.roxandi.manimals.modules.health.domain.diseaseRisk
import dev.roxandi.manimals.modules.health.domain.immunity
import dev.roxandi.manimals.modules.health.domain.oldAgeAt
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException

/** Persistent lifespan, disease progression, and veterinary treatment. */
@Suppress("TooManyFunctions", "ReturnCount")
public class HealthModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val async: (() -> Unit) -> Unit,
    private val nextTick: (Entity, () -> Unit) -> Unit,
    private val stallDirt: (Location) -> Double,
    private val nearbyEntities: (Location, Double) -> Collection<Entity>,
    private val professions: Boolean = false,
) : AnimalModule,
    Listener {
    override val id: NamespacedId = NamespacedId.of("health")
    private val control get() = services.control()
    private lateinit var registries: Registries
    private val awaitingKinship = ConcurrentHashMap<UUID, Any>()

    override fun onLoad(registries: Registries) {
        this.registries = registries
        registries.moduleData.register(HealthData)
        registries.guiTabs.register(diagnosisTab(::state))
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this as Listener)
        awaitingKinship.clear()
    }

    override fun onForget(animal: Animal) = onDematerialize(animal)

    override fun onDematerialize(animal: Animal) {
        awaitingKinship.remove(animal.id)
    }

    @EventHandler
    public fun died(event: AnimalDeathEvent) {
        if (event.animal.profile.allows("health")) journal(event.animal, JournalKind.DEATH, event.cause)
    }

    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val species = services.species().get(animal.species) ?: return
        val window = species.aging.deathWindow
        if (window == null && species.diseases.isEmpty()) return
        val before = state(animal) ?: return
        if (turn.catchUp) {
            if (window != null) {
                val unloaded = before.unloadedAge + turn.elapsed.coerceAtMost(Long.MAX_VALUE - before.unloadedAge)
                save(animal, before.copy(unloadedAge = unloaded))
            }
        } else {
            val body = control.body(animal)?.takeUnless(Mob::isDead) ?: return
            if (window != null && shouldDie(animal, before, window)) {
                control.damage(animal, body.health, "old_age")
            } else if (species.diseases.isNotEmpty()) {
                illnessTurn(animal, body, before, species.diseases, turn.season)
            }
        }
    }

    private fun shouldDie(
        animal: Animal,
        before: HealthState,
        window: Long,
    ): Boolean {
        val lifespan = animal.geneNumbers["lifespan"]?.toLong()?.takeIf { it > 0 } ?: return false
        if (window <= 0) return false
        val age = before.unloadedAge + animal.livedTicks.coerceAtMost(Long.MAX_VALUE - before.unloadedAge)
        if (age <= lifespan) return false
        return age >= oldAgeAt(lifespan, window, SeededRandom(animal.id.mostSignificantBits).stream(AGING_STREAM))
    }

    private fun illnessTurn(
        animal: Animal,
        body: Mob,
        before: HealthState,
        diseases: Map<String, DiseaseSpec>,
        season: String?,
    ) {
        val now = services.gameTick()
        val day = now / TimeUnit.GAME_DAY.ticks
        if (day > before.riskDay) {
            val hasRisk = diseases.values.any { it.immunityPenalty > 0.0 }
            if (!hasRisk || hasKinship(animal, body, before)) {
                save(animal, before.copy(riskDay = day))
                for ((id, spec) in diseases) {
                    if (id in before.illnesses || spec.dailyRisk == 0.0) continue
                    val roll = random(animal, id, day).stream(DAILY_RISK).nextDouble()
                    if (roll < risk(animal, body.location, spec, before, season)) infect(animal, id)
                }
            }
        }
        for ((id, progress) in before.illnesses) {
            if (body.isDead) break
            diseases[id]?.let { pulse(animal, body, id, it, progress, now) }
        }
    }

    private fun risk(
        animal: Animal,
        where: Location,
        spec: DiseaseSpec,
        health: HealthState,
        season: String?,
    ): Double {
        val factors = spec.risk
        val crowd = factors.crowdRadius > 0.0 && nearby(where, factors.crowdRadius, animal).size >= factors.crowdLimit
        val hungry = (control.needs(animal)[HUNGER] ?: 100.0) < factors.hungryBelow
        return diseaseRisk(
            spec.dailyRisk,
            if (crowd) factors.crowding else 1.0,
            if (stallDirt(where) > factors.dirtyAbove) factors.dirt else 1.0,
            if (hungry) factors.hunger else 1.0,
            factors.seasons[season] ?: 1.0,
            immune(animal, spec, health),
        )
    }

    private fun pulse(
        animal: Animal,
        body: Mob,
        id: String,
        spec: DiseaseSpec,
        progress: Illness,
        now: Long,
    ) {
        val symptoms = spec.symptoms?.takeIf { now - progress.lastDamage >= it.interval }
        val contagion = spec.contagion?.takeIf { now - progress.lastSpread >= it.interval }
        if (symptoms == null && contagion == null) return
        val current = state(animal) ?: return
        val changed =
            Illness(
                lastDamage = if (symptoms == null) progress.lastDamage else now,
                lastSpread = if (contagion == null) progress.lastSpread else now,
            )
        save(animal, current.copy(illnesses = current.illnesses + (id to changed)))
        if (contagion != null) {
            spread(animal, body.location, id, spec, contagion, now)
        }
        if (symptoms != null) control.damage(animal, symptoms.damage, "disease:$id")
    }

    private fun spread(
        animal: Animal,
        where: Location,
        id: String,
        spec: DiseaseSpec,
        contagion: ContagionSpec,
        now: Long,
    ) {
        for ((targetBody, target) in nearby(where, contagion.radius, animal)) {
            val health = state(target)?.takeUnless { id in it.illnesses } ?: continue
            if (spec.immunityPenalty == 0.0 || hasKinship(target, targetBody, health)) {
                val chance =
                    contagiousChance(
                        targetBody.location.distanceSquared(where),
                        contagion.radius,
                        contagion.chance,
                        immune(target, spec, health),
                    )
                val roll = random(target, id, now xor animal.id.leastSignificantBits).stream(CONTAGION).nextDouble()
                if (roll < chance) infect(target, id)
            }
        }
    }

    private fun infect(
        animal: Animal,
        disease: String,
    ) {
        val health = state(animal) ?: return
        if (disease in health.illnesses) return
        val now = services.gameTick()
        if (save(animal, health.copy(illnesses = health.illnesses + (disease to Illness(now, now))))) {
            if (health.illnesses.isEmpty()) control.emit(animal, "signal", mapOf("name" to "sick"))
            journal(animal, JournalKind.DISEASE, disease)
        }
    }

    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        val health = state(animal) ?: return false
        val diseases =
            services
                .species()
                .get(animal.species)
                ?.diseases
                .orEmpty()
        val held = registries.itemProviders.refOf(item) ?: return false
        val diagnosis =
            health.illnesses.keys
                .sorted()
                .firstOrNull { diseases[it]?.cure?.item == held } ?: return false
        val cure = checkNotNull(diseases[diagnosis]?.cure)
        val vet = player.hasPermission(VETERINARIAN) || (professions && player.hasPermission("manimals.profession.vet"))
        val roll = random(animal, diagnosis, health.treatments).nextDouble()
        val works = roll < cureChance(cure.chance, vet, cure.vetMultiplier)
        val remaining = if (works) health.illnesses - diagnosis else health.illnesses
        if (save(animal, health.copy(illnesses = remaining, treatments = health.treatments + 1))) {
            if (player.gameMode != GameMode.CREATIVE) item.amount -= 1
            val message = if (works) "health.treatment.success" else "health.treatment.failure"
            player.sendMessage(MiniMessage.miniMessage().deserialize(services.texts().line(message, player)))
            if (works) {
                journal(animal, JournalKind.CURE, diagnosis)
                if (remaining.isEmpty()) control.emit(animal, "signal", mapOf("name" to "cured"))
            }
        }
        return true
    }

    private fun hasKinship(
        animal: Animal,
        body: Mob,
        before: HealthState,
    ): Boolean {
        val pedigree = services.pedigree() ?: return true
        if (before.inbreeding != null) return true
        val request = Any()
        if (awaitingKinship.putIfAbsent(animal.id, request) == null) {
            async {
                val kinship =
                    try {
                        pedigree.parents(animal.id)?.let { pedigree.inbreeding(it.sire, it.dam) } ?: 0.0
                    } catch (failure: ExecutionException) {
                        plugin.logger.warning("Cannot calculate disease immunity: ${failure.cause?.message}")
                        null
                    }
                nextTick(body) {
                    if (!awaitingKinship.remove(animal.id, request)) return@nextTick
                    val current = state(animal)
                    if (kinship != null && current != null) save(animal, current.copy(inbreeding = kinship))
                }
            }
        }
        return false
    }

    private fun journal(
        animal: Animal,
        kind: JournalKind,
        detail: String,
    ) {
        services.pedigree()?.note(animal.id, services.gameTick(), kind, detail)
        services.lifeJournal()?.record(animal, "$kind $detail")
    }

    private fun nearby(
        where: Location,
        radius: Double,
        animal: Animal,
    ): List<Pair<Mob, Animal>> =
        nearbyEntities(where, radius).filterIsInstance<Mob>().mapNotNull { body ->
            val target = services.animals().get(body) ?: return@mapNotNull null
            val eligible = target.id != animal.id && target.species == animal.species
            val close = body.location.distanceSquared(where) <= radius * radius
            if (eligible && close && !body.isDead) {
                body to target
            } else {
                null
            }
        }

    private fun save(
        animal: Animal,
        value: HealthState,
    ): Boolean = control.writeData(animal, HealthData, value)

    private fun state(animal: Animal): HealthState? =
        try {
            if (control.allows(animal, "health")) control.readData(animal, HealthData) ?: HealthState() else null
        } catch (_: IllegalArgumentException) {
            null
        }
}

private val HUNGER = NamespacedId.of("hunger")
private const val VETERINARIAN = "manimals.vet"
private const val AGING_STREAM = 17L
private const val DAILY_RISK = 18L
private const val CONTAGION = 19L

private fun immune(
    animal: Animal,
    spec: DiseaseSpec,
    health: HealthState,
): Double = immunity(animal.geneNumbers["immunity"] ?: spec.immunity, health.inbreeding ?: 0.0, spec.immunityPenalty)

private fun random(
    animal: Animal,
    disease: String,
    ordinal: Long,
): SeededRandom = SeededRandom(animal.id.leastSignificantBits xor ordinal).stream(disease.hashCode().toLong())

private fun diagnosisTab(state: (Animal) -> HealthState?): GuiTab =
    object : GuiTab {
        override val id = NamespacedId.of("diagnosis")
        override val slot = 22
        override val permission = VETERINARIAN
        override val icon = "minecraft:glass_bottle"
        override val title = "health.diagnosis.title"
        override val lines = listOf("health.diagnosis.line")

        override fun values(animal: Animal): Map<String, String> =
            mapOf(
                "diseases" to
                    state(animal)
                        ?.illnesses
                        ?.keys
                        .orEmpty()
                        .sorted()
                        .joinToString()
                        .ifEmpty { "—" },
            )
    }
