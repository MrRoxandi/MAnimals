package dev.roxandi.manimals.modules.taming

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.TamingMethods
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.settings
import dev.roxandi.manimals.modules.taming.config.tamingRules
import dev.roxandi.manimals.modules.taming.domain.BreakingSessions
import dev.roxandi.manimals.modules.taming.domain.Hold
import dev.roxandi.manimals.modules.taming.domain.MAX_TRUST
import dev.roxandi.manimals.modules.taming.domain.TamingRules
import dev.roxandi.manimals.modules.taming.domain.TamingState
import dev.roxandi.manimals.modules.taming.domain.beaten
import dev.roxandi.manimals.modules.taming.domain.breakingHolds
import dev.roxandi.manimals.modules.taming.domain.captureChance
import dev.roxandi.manimals.modules.taming.domain.feedingChance
import dev.roxandi.manimals.modules.taming.domain.treat
import dev.roxandi.manimals.modules.taming.domain.upkeep
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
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

    private val control get() = services.control()
    private val breaking = BreakingSessions()

    @Volatile
    private var rules = TamingRules()

    override fun onLoad(registries: Registries) {
        if (registries.moduleData.get(TamingData.id) !== TamingData) registries.moduleData.register(TamingData)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        readRules(snapshot)
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onReload(snapshot: ContentSnapshot) {
        readRules(snapshot)
        breaking.clear()
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this as Listener)
        breaking.clear()
    }

    override fun onForget(animal: Animal) = onDematerialize(animal)

    override fun onDematerialize(animal: Animal) = breaking.forget(animal.id)

    @EventHandler
    public fun left(event: PlayerQuitEvent) = breaking.quit(event.player.uniqueId)

    override fun owner(animal: Animal): UUID? = state(animal)?.owner

    override fun hasWildBond(animal: Animal): Boolean =
        try {
            control.allows(animal, "taming") && control.readData(animal, TamingData)?.let { it.owner == null } == true
        } catch (_: IllegalArgumentException) {
            false
        }

    override fun transfer(
        animal: Animal,
        previous: UUID,
        owner: UUID,
    ): Boolean {
        if (services.companions()?.managed(animal.id) == true) return false
        val profile = control.profile(animal) ?: return false
        if (!profile.allows("ownership") || previous == owner || owner(animal) != previous) return false
        val recipient = services.identities()?.session(owner)
        if (!AnimalTameEvent(animal, owner, "transfer").callEvent()) return false
        if (recipient?.current() == false) return false
        if (control.profile(animal) !== profile || services.companions()?.managed(animal.id) == true) return false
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
        if (wild(animal, method) == null) return false
        return finishTaming(animal, player, method, trust)
    }

    private fun finishTaming(
        animal: Animal,
        player: UUID,
        method: String,
        trust: Double,
        stillValid: () -> Boolean = { true },
    ): Boolean {
        val profile = control.profile(animal) ?: return false
        if (!AnimalTameEvent(animal, player, method).callEvent() || !stillValid() ||
            control.profile(animal) !== profile
        ) {
            return false
        }
        val current = wild(animal, method) ?: return false
        val start = (profile.startTrust ?: trust).coerceIn(0.0, MAX_TRUST)
        val tamed = current.copy(owner = player, trust = start, lastCheck = services.gameTick(), absentSince = -1)
        if (!control.writeData(animal, TamingData, tamed)) return false
        breaking.forget(animal.id)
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
        if (services.companions()?.managed(animal.id) == true) return false
        val current = state(animal)?.takeIf { it.owner != null } ?: return false
        if (!control.writeData(animal, TamingData, TamingState(lastCheck = services.gameTick(), imprintDone = true))) {
            return false
        }
        AnimalBondChangeEvent(animal, current.trust, 0.0, reason).callEvent()
        return true
    }

    /** Feeding consumes the click before the modules receive it through [onInteract]. */
    public fun interruptBreaking(
        animal: Animal,
        player: UUID,
    ) = breaking.interrupt(animal.id, player)

    /** A favourite accepted from a hand. The animal snapshot still has the satisfaction from before the meal. */
    public fun accept(
        animal: Animal,
        player: UUID,
    ) {
        val current = state(animal) ?: return
        if (current.owner == player) {
            treat(current, services.gameTick(), rules)?.let { change(animal, current, it, BondReasons.CARE) }
        } else if (current.owner == null && allows(animal, TamingMethods.FEEDING)) {
            val docility = animal.personality["docility"] ?: MIDDLE
            val hunger = 1.0 - (animal.needs[HUNGER] ?: FULL) / FULL
            val chance = feedingChance(rules, docility, hunger.coerceIn(0.0, 1.0))
            if (roll(animal, player) < chance) tame(animal, player, TamingMethods.FEEDING, rules.startTrust)
        }
    }

    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        val actor = player.uniqueId
        val body = if (item.type.isAir && wild(animal, TamingMethods.BREAKING) != null) control.body(animal) else null
        if (body == null || !canHold(player, body)) {
            interruptBreaking(animal, actor)
            return false
        }
        val settings = rules
        val docility = animal.personality["docility"] ?: MIDDLE
        val required = breakingHolds(settings, docility)
        when (breaking.hold(animal.id, actor, body.entityId, services.gameTick(), settings.breakingWindow, required)) {
            Hold.HOLDING -> {
                say(player, "taming.holding")
            }

            Hold.COOLDOWN -> {
                say(player, "taming.retry")
            }

            Hold.READY -> {
                val tamed =
                    finishTaming(animal, actor, TamingMethods.BREAKING, settings.startTrust) {
                        settings === rules && control.body(animal) === body && canHold(player, body)
                    }
                if (player.isOnline) say(player, if (tamed) "taming.broken" else "taming.retry")
            }
        }
        return true
    }

    private fun canHold(
        player: Player,
        body: Mob,
    ): Boolean =
        player.isOnline && !player.isDead && body.isValid && player.world == body.world &&
            player.inventory.itemInMainHand.type.isAir

    private fun wild(
        animal: Animal,
        method: String,
    ): TamingState? =
        if (allows(animal, method) && services.companions()?.managed(animal.id) != true) {
            state(animal)?.takeIf { it.owner == null }
        } else {
            null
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
        val online = plugin.server.getPlayer(owner) != null
        if (animal.profile.pauseOffline) {
            current = current.copy(lastCheck = services.gameTick() - turn.elapsed, absentSince = -1)
            if (!online) {
                control.writeData(animal, TamingData, current.copy(lastCheck = services.gameTick()))
                return
            }
        }
        val satisfaction = control.needs(animal)[HUNGER] ?: FULL
        val result =
            upkeep(current, services.gameTick(), online, satisfaction, rules) { day ->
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
            if (control.allows(animal, "taming")) control.readData(animal, TamingData) ?: TamingState() else null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun readRules(snapshot: ContentSnapshot) {
        rules = tamingRules(snapshot.settings(dataFolder), log)
    }
}

private val HUNGER = NamespacedId.of("hunger")
private const val FULL = 100.0
private const val MIDDLE = 0.5
