package dev.roxandi.manimals.modules.taming

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.TamingMethods
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.taming.config.tamingRules
import dev.roxandi.manimals.modules.taming.domain.MAX_TRUST
import dev.roxandi.manimals.modules.taming.domain.TamingRules
import dev.roxandi.manimals.modules.taming.domain.TamingState
import dev.roxandi.manimals.modules.taming.domain.beaten
import dev.roxandi.manimals.modules.taming.domain.captureChance
import dev.roxandi.manimals.modules.taming.domain.feedingChance
import dev.roxandi.manimals.modules.taming.domain.hold
import dev.roxandi.manimals.modules.taming.domain.treat
import dev.roxandi.manimals.modules.taming.domain.upkeep
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Taming methods, the trust scale and running away (R-TAME-01 … R-TAME-05, R-TAME-07). */
@Suppress("TooManyFunctions", "ReturnCount")
public class TamingModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val dataFolder: Path? = null,
    private val log: (String) -> Unit = {},
) : AnimalModule,
    Taming,
    Listener {
    override val id: NamespacedId = NamespacedId.of("taming")

    private lateinit var registries: Registries
    private val control get() = services.control()

    @Volatile
    private var rules = TamingRules()

    override fun onLoad(registries: Registries) {
        this.registries = registries
        registries.moduleData.register(TamingData)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        readRules()
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onReload(snapshot: ContentSnapshot) = readRules()

    override fun onDisable() = HandlerList.unregisterAll(this as Listener)

    override fun owner(animal: Animal): UUID? = state(animal)?.owner

    override fun transfer(
        animal: Animal,
        previous: UUID,
        owner: UUID,
    ): Boolean {
        if (previous == owner || owner(animal) != previous) return false
        if (!AnimalTameEvent(animal, owner, "transfer").callEvent()) return false
        val current = state(animal)?.takeIf { it.owner == previous } ?: return false
        val next = current.copy(owner = owner, lastCheck = services.gameTick(), absentSince = -1)
        if (!control.writeData(animal, TamingData, next)) return false
        AnimalOwnershipTransfer(animal, previous, owner).callEvent()
        return true
    }

    override fun trust(animal: Animal): Double = state(animal)?.takeIf { it.owner != null }?.trust ?: 0.0

    override fun tame(
        animal: Animal,
        player: UUID,
        method: String,
        trust: Double,
    ): Boolean {
        val current = state(animal) ?: return false
        if (current.owner != null || !allows(animal, method)) return false
        if (!AnimalTameEvent(animal, player, method).callEvent()) return false
        val start = trust.coerceIn(0.0, MAX_TRUST)
        val tamed = current.copy(owner = player, trust = start, lastCheck = services.gameTick(), absentSince = -1)
        if (!control.writeData(animal, TamingData, tamed)) return false
        AnimalBondChangeEvent(animal, 0.0, start, BondReasons.TAMED).callEvent()
        return true
    }

    override fun capture(
        animal: Animal,
        player: Player,
        base: Double,
        healthShare: Double,
    ): Boolean {
        if (!allows(animal, TamingMethods.CAPTURE)) return false
        val chance = captureChance(base, healthShare)
        return roll(animal, player.uniqueId) < chance &&
            tame(animal, player.uniqueId, TamingMethods.CAPTURE, rules.startTrust)
    }

    override fun addTrust(
        animal: Animal,
        delta: Double,
        reason: String,
    ): Double {
        val current = state(animal)?.takeIf { it.owner != null } ?: return 0.0
        return change(animal, current, current.copy(trust = (current.trust + delta).coerceIn(0.0, MAX_TRUST)), reason)
    }

    override fun abandon(
        animal: Animal,
        reason: String,
    ): Boolean {
        val current = state(animal)?.takeIf { it.owner != null } ?: return false
        if (!control.writeData(animal, TamingData, TamingState(lastCheck = services.gameTick(), imprintDone = true))) {
            return false
        }
        AnimalBondChangeEvent(animal, current.trust, 0.0, reason).callEvent()
        return true
    }

    @Suppress("CyclomaticComplexMethod")
    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        val species = services.species().get(animal.species)?.takeIf { it.taming.isNotEmpty() } ?: return false
        val current = state(animal) ?: return false
        val docility = animal.personality["docility"] ?: MIDDLE
        val now = services.gameTick()
        if (current.owner == null) {
            if (TamingMethods.FEEDING in species.taming && favourite(species, item)) {
                val hunger = 1.0 - (control.needs(animal)[HUNGER] ?: FULL) / FULL
                val chance = feedingChance(rules, docility, hunger.coerceIn(0.0, 1.0))
                if (roll(animal, player.uniqueId) <
                    chance
                ) {
                    tame(animal, player.uniqueId, TamingMethods.FEEDING, rules.startTrust)
                }
                return false
            }
            if (TamingMethods.BREAKING in species.taming && item.type.isAir) {
                val (next, done) = hold(current, now, rules, docility)
                control.writeData(animal, TamingData, next)
                val tamed = done && tame(animal, player.uniqueId, TamingMethods.BREAKING, rules.startTrust)
                say(player, if (tamed) "taming.broken" else "taming.holding")
                return true
            }
            return false
        }
        if (current.owner == player.uniqueId && favourite(species, item)) {
            treat(current, now, rules)?.let { change(animal, current, it, BondReasons.CARE) }
        }
        return false
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun struck(event: EntityDamageEvent) {
        if (event.finalDamage <= 0) return
        val attacker = event.damageSource.causingEntity as? Player ?: return
        val animal = services.animals().get(event.entity) ?: return
        val current = state(animal)?.takeIf { it.owner == attacker.uniqueId } ?: return
        change(animal, current, beaten(current, services.gameTick(), rules), BondReasons.HIT)
    }

    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val species = services.species().get(animal.species)?.takeIf { it.taming.isNotEmpty() } ?: return
        var current = state(animal) ?: return
        if (!current.imprintDone) {
            current = current.copy(imprintDone = true)
            control.writeData(animal, TamingData, current)
            val imprint = services.reproduction()?.imprint(animal)?.takeIf { it.owner }
            if (imprint != null && TamingMethods.IMPRINTING in species.taming) {
                tame(animal, imprint.player, TamingMethods.IMPRINTING, imprint.trust)
                current = state(animal) ?: return
            }
        }
        val owner = current.owner ?: return
        val satisfaction = control.needs(animal)[HUNGER] ?: FULL
        val result =
            upkeep(current, services.gameTick(), plugin.server.getPlayer(owner) != null, satisfaction, rules) { day ->
                SeededRandom(animal.id.leastSignificantBits xor day).nextDouble()
            }
        if (result.flees) {
            abandon(animal, BondReasons.FLED)
        } else {
            change(animal, current, result.state, result.reason ?: BondReasons.CARE)
        }
    }

    private fun change(
        animal: Animal,
        before: TamingState,
        after: TamingState,
        reason: String,
    ): Double {
        if (after == before) return after.trust
        if (!control.writeData(animal, TamingData, after)) return before.trust
        if (after.trust != before.trust) AnimalBondChangeEvent(animal, before.trust, after.trust, reason).callEvent()
        return after.trust
    }

    private fun allows(
        animal: Animal,
        method: String,
    ): Boolean =
        services
            .species()
            .get(animal.species)
            ?.taming
            ?.contains(method) == true

    private fun favourite(
        species: CompiledSpecies,
        item: ItemStack,
    ): Boolean {
        val favourite = species.needs[HUNGER]?.favorite ?: return false
        return registries.itemProviders.refOf(item)?.toString() == favourite
    }

    private fun roll(
        animal: Animal,
        player: UUID,
    ): Double =
        SeededRandom(animal.id.leastSignificantBits xor player.mostSignificantBits xor services.gameTick()).nextDouble()

    private fun say(
        player: Player,
        key: String,
    ) = player.sendMessage(MiniMessage.miniMessage().deserialize(services.texts().line(key, player)))

    private fun state(animal: Animal): TamingState? =
        try {
            control.readData(animal, TamingData) ?: TamingState()
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun readRules() {
        val text = dataFolder?.resolve("config.yml")?.takeIf(Files::isRegularFile)?.let(Files::readString)
        rules = tamingRules(text?.let { YamlLoader.load("config.yml", it).root as? MapNode }, log)
    }
}

private val HUNGER = NamespacedId.of("hunger")
private const val FULL = 100.0
private const val MIDDLE = 0.5
