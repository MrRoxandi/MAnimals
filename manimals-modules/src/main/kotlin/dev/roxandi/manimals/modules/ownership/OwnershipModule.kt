package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBirthEvent
import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.CompanionOwnership
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.ReproductionSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.modules.ownership.config.ownershipRules
import dev.roxandi.manimals.modules.ownership.domain.OwnershipRules
import dev.roxandi.manimals.modules.ownership.domain.OwnershipState
import dev.roxandi.manimals.modules.ownership.domain.allowed
import dev.roxandi.manimals.modules.ownership.domain.chunkFull
import dev.roxandi.manimals.modules.ownership.domain.cleanName
import dev.roxandi.manimals.modules.ownership.domain.flushDue
import dev.roxandi.manimals.modules.ownership.domain.grant
import dev.roxandi.manimals.modules.ownership.domain.knownRights
import dev.roxandi.manimals.modules.ownership.domain.limitOf
import dev.roxandi.manimals.modules.ownership.domain.overLimit
import dev.roxandi.manimals.modules.ownership.domain.revoke
import dev.roxandi.manimals.modules.settings
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.EntitiesUnloadEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Access, limits, release, the owners index and the whistle (R-OWN-01, R-OWN-02, R-OWN-04, R-OWN-05, R-SIM-09). */
@Suppress("TooManyFunctions", "ReturnCount")
public class OwnershipModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val dataFolder: Path? = null,
    private val log: (String) -> Unit = {},
    // Keep the existing constructor signature; recall now requires both entities to be local.
    @Suppress("UNUSED_PARAMETER") schedule: (Location, () -> Unit) -> Unit = { _, task -> task() },
    private val onEntity: (Entity, () -> Unit) -> Unit = { _, task -> task() },
    private val runAsync: (() -> Unit) -> Unit = { it() },
    private val isFood: (CompiledSpecies, ItemStack) -> Boolean = { spec, _ ->
        spec.needs.values.any { it.diet.isNotEmpty() }
    },
) : AnimalModule,
    Ownership,
    CompanionOwnership,
    Homes by PetHomes(services, plugin),
    OwnershipLifecycle,
    Listener {
    override val id: NamespacedId = NamespacedId.of("ownership")
    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("taming"))

    @Volatile
    private var rules = OwnershipRules()

    @Volatile
    private var active = false
    private val groups = CopyOnWriteArrayList<AccessGroupProvider>()
    private val reads = OwnerReads(services::ownerIndex, runAsync, log)
    private val recalls = ManualRecall(services, this, reads) { rules.takeIf { active } }
    private val hatchlings = ConcurrentHashMap<UUID, UUID>()
    private val flushed = ConcurrentHashMap<UUID, Long>()
    private val control get() = services.control()

    private lateinit var registries: Registries

    override fun onLoad(registries: Registries) {
        this.registries = registries
        if (registries.moduleData.get(OwnershipData.id) !== OwnershipData) registries.moduleData.register(OwnershipData)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        readRules(snapshot)
        active = true
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.onlinePlayers.forEach { reads.join(it.uniqueId) }
    }

    override fun onReload(snapshot: ContentSnapshot) = readRules(snapshot)

    override fun onDisable() {
        active = false
        recalls.clear()
        HandlerList.unregisterAll(this as Listener)
        reads.close()
        hatchlings.clear()
        flushed.clear()
    }

    override fun onForget(animal: Animal) {
        hatchlings.remove(animal.id)
        flushed.remove(animal.id)
        if (services.companions()?.managed(animal.id) == true) {
            reads.detached(animal.id, OwnerStatus.UNKNOWN)
            return
        }
        services.ownerIndex()?.remove(animal.id)
        reads.detached(animal.id, OwnerStatus.DECEASED)
    }

    override fun bound(animal: Animal) {
        val current = services.animals().loaded(animal.id) ?: return
        if (!current.profile.allows("ownership") || !current.profile.allows("taming")) {
            reads.detached(animal.id, OwnerStatus.UNKNOWN)
            return
        }
        val owner = owner(current)
        if (owner != null) {
            val data = state(current) ?: return
            store(current, owner, data.name)
        } else if (state(current, requireSaved = true) != null && services.taming()?.hasWildBond(current) == true) {
            services.ownerIndex()?.remove(current.id)
            reads.remove(current.id)
        }
    }

    override fun detached(
        animal: UUID,
        status: OwnerStatus,
    ) {
        hatchlings.remove(animal)
        flushed.remove(animal)
        reads.detached(animal, status)
    }

    override fun addGroups(provider: AccessGroupProvider) {
        groups += provider
    }

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ): Boolean {
        if (!control.allows(animal, "ownership")) return false
        val owner = services.taming()?.owner(animal)
        if (owner == null) return true
        val actor = services.identities()?.session(player)
        val granted =
            allowed(owner, state(animal) ?: OwnershipState(), player, right) { id, member ->
                groups.any { member in it.members(id) }
            }
        return granted && actor?.allows(animal.id, right) != false
    }

    override fun access(animal: Animal): Map<UUID, Set<String>> = state(animal)?.access.orEmpty()

    override fun grant(
        animal: Animal,
        player: UUID,
        rights: Set<String>,
    ): Boolean {
        val known = knownRights(rights)
        val current = state(animal)
        val owner = owner(animal)
        if (known.isEmpty() || current == null) return false
        if (owner == null || owner == player) return false
        return control.writeData(animal, OwnershipData, current.grant(player, known))
    }

    override fun revoke(
        animal: Animal,
        player: UUID,
    ): Boolean {
        val current = state(animal)?.takeIf { player in it.access } ?: return false
        return control.writeData(animal, OwnershipData, current.revoke(player))
    }

    override fun release(animal: Animal): Boolean =
        confirmed(animal) && services.taming()?.abandon(animal, BondReasons.RELEASED) == true

    private fun confirmed(animal: Animal): Boolean {
        val current = services.animals().loaded(animal.id) ?: return false
        if (!current.profile.allows("ownership")) return false
        val owner = owner(current) ?: return false
        return (ownedState(owner) as? OwnerRead.Ready)?.list?.any { it.entry.id == animal.id } == true
    }

    override fun rename(
        animal: Animal,
        name: String?,
    ): Boolean {
        if (!confirmed(animal)) return false
        val owner = owner(animal) ?: return false
        val current = state(animal) ?: return false
        val clean = cleanName(name, rules.nameLength)
        if (!control.writeData(animal, OwnershipData, current.copy(name = clean))) return false
        control.body(animal)?.customName(clean?.let(Component::text))
        store(animal, owner, clean)
        return true
    }

    @EventHandler
    public fun joined(event: PlayerJoinEvent) = reads.join(event.player.uniqueId)

    @EventHandler
    public fun left(event: PlayerQuitEvent) = reads.leave(event.player.uniqueId)

    override fun ownedState(player: UUID): OwnerRead = reads.state(player)

    override fun getOwned(player: UUID): java.util.concurrent.CompletionStage<OwnerRead> = reads.get(player)

    override fun owned(player: UUID): List<OwnedAnimal> =
        (ownedState(player) as? OwnerRead.Ready)?.list?.map { it.entry }.orEmpty()

    override fun limit(player: Player): Int =
        limitOf(player.effectivePermissions.filter { it.value }.map { it.permission }, rules.defaultLimit)

    override fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit,
    ) {
        val revision = reads.revision(animal) ?: reads.revision(animal, player.uniqueId)
        val actor = services.identities()?.session(player.uniqueId)
        onEntity(player) {
            done(tryRecall(animal, player, actor) { it == revision } == RecallResult.RECALLED)
        }
    }

    override fun recall(
        animal: UUID,
        player: Player,
        done: (RecallResult) -> Unit,
    ) {
        done(tryRecall(animal, player, services.identities()?.session(player.uniqueId)) { true })
    }

    override fun landing(
        player: Player,
        body: org.bukkit.entity.Mob,
        animal: Animal,
    ): Location? = recalls.landing(player, body, animal)

    override fun inactive(entry: OwnedAnimal) {
        reads.put(entry, false)
        reads.detached(entry.id, OwnerStatus.STORED)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun tryRecall(
        animal: UUID,
        player: Player,
        actor: ActorSession?,
        acceptsRevision: (Long) -> Boolean,
    ): RecallResult =
        try {
            recalls.move(animal, player, actor, ::savePosition, acceptsRevision)
        } catch (failure: RuntimeException) {
            log("MAnimals: recall of $animal failed: ${failure.message}")
            RecallResult.FAILED
        }

    /** The nearest player must still be local and have a known free slot at hatch time. */
    public fun canImprint(owner: UUID): Boolean {
        val player = plugin.server.getPlayer(owner) ?: return false
        if (!plugin.server.isOwnedByCurrentRegion(player)) return false
        val count = countOf(owner) ?: return false
        return !overLimit(count, limit(player))
    }

    // Several eggs can hatch before taming runs on the first simulation turn.
    @EventHandler(priority = EventPriority.MONITOR)
    public fun born(event: AnimalBirthEvent) {
        if (!control.allows(event.newborn, "ownership")) return
        val imprint = services.reproduction()?.imprint(event.newborn) ?: return
        if (imprint.owner) hatchlings[event.newborn.id] = imprint.player
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public fun taming(event: AnimalTameEvent) {
        val reserved = services.companions()?.reserved(event.player, event.animal.id) == true
        if (!allowedTaming(event, reserved)) {
            event.isCancelled = true
            return
        }
        hatchlings.remove(event.animal.id, event.player)
        val player = plugin.server.getPlayer(event.player)
        if (!local(player)) {
            event.isCancelled = true
            return
        }
        val count = countOf(event.player)
        if (count == null) {
            event.isCancelled = true
            player?.let { say(it, "animals.failed", emptyMap()) }
            return
        }
        checkLimit(event, player, if (reserved) count - 1 else count)
    }

    private fun allowedTaming(
        event: AnimalTameEvent,
        reserved: Boolean,
    ): Boolean {
        val adoption = reserved && event.method == "adopt" && event.animal.profile.allowAdoption
        return adoption || control.allows(event.animal, "ownership")
    }

    private fun checkLimit(
        event: AnimalTameEvent,
        player: Player?,
        count: Int,
    ) {
        val limit = player?.let(::limit) ?: rules.defaultLimit
        val body = control.body(event.animal)
        val reason =
            when {
                overLimit(count, limit) -> "ownership.limit"

                rules.perChunk > 0 && event.method != "transfer" && body != null &&
                    chunkFull(
                        animalsIn(body.chunk, body),
                        rules.perChunk,
                    )
                -> "ownership.chunk"

                else -> null
            }
        if (reason != null) {
            event.isCancelled = true
            player?.let { say(it, reason, mapOf("limit" to limit.toString())) }
        }
    }

    private fun local(player: Player?): Boolean = player == null || plugin.server.isOwnedByCurrentRegion(player)

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public fun birth(event: AnimalBirthEvent.Pre) {
        if (rules.perChunk > 0 && chunkFull(animalsIn(event.location.chunk), rules.perChunk)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public fun transferred(event: AnimalOwnershipTransfer) {
        val animal = services.animals().loaded(event.animal.id) ?: return
        if (!animal.profile.allows("ownership")) return
        if (owner(animal) != event.owner) return
        val name = state(animal)?.name
        control.writeData(animal, OwnershipData, OwnershipState(name = name))
        store(animal, event.owner, name, newOwner = true)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public fun bond(event: AnimalBondChangeEvent) {
        val animal = event.animal
        if (!control.allows(animal, "ownership")) return
        when (event.reason) {
            BondReasons.TAMED -> {
                val owner = owner(animal) ?: return
                control.writeData(animal, OwnershipData, OwnershipState())
                store(animal, owner, null, newOwner = true)
            }

            BondReasons.FLED, BondReasons.RELEASED -> {
                if (control.body(animal) == null || owner(animal) != null) return
                services.ownerIndex()?.remove(animal.id)
                reads.remove(animal.id)
                control.writeData(animal, OwnershipData, OwnershipState())
                control.body(animal)?.customName(null)
                flushed.remove(animal.id)
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public fun damaged(event: EntityDamageEvent) {
        val player = event.damageSource.causingEntity as? Player ?: return
        val animal = services.animals().get(event.entity) ?: return
        if (!animal.profile.allows("ownership")) return
        if (!player.hasPermission(BYPASS) && !can(animal, player.uniqueId, AccessRights.SLAUGHTER)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public fun interacted(event: PlayerInteractEntityEvent) {
        val animal = services.animals().get(event.rightClicked) ?: return
        if (!animal.profile.allows("ownership")) return
        val player = event.player
        if (services.taming()?.owner(animal) == null || player.hasPermission(BYPASS)) return
        val held = player.inventory.getItem(event.hand)
        if (held.type.isAir) return
        val right = interactionRight(animal, player, held, event.hand)
        if (!can(animal, player.uniqueId, right)) {
            event.isCancelled = true
            say(player, "ownership.denied", emptyMap())
        }
    }

    private fun interactionRight(
        animal: Animal,
        player: Player,
        stack: ItemStack,
        hand: EquipmentSlot,
    ): String {
        val held = stack.type
        if (held == Material.LEAD) return AccessRights.MANAGE
        if (held == Material.BUCKET || held == Material.GLASS_BOTTLE) return AccessRights.MILK
        if (hand != EquipmentSlot.HAND || (!player.isSneaking && held != Material.CHEST)) return AccessRights.FEED
        val spec = services.species().get(animal.species) ?: return AccessRights.FEED
        if (player.isSneaking) breedingRight(spec.reproduction, stack)?.let { return it }
        val tool = if (held == Material.CHEST) "bags" in spec.cosmeticSlots else held in GESTURES
        if (tool && services.modules().get(INTERACTIONS) != null && !isFood(spec, stack)) return AccessRights.MANAGE
        return AccessRights.FEED
    }

    private fun breedingRight(
        spec: ReproductionSpec?,
        stack: ItemStack,
    ): String? {
        if (spec == null) return null
        val item = registries.itemProviders.refOf(stack) ?: return null
        return when (item) {
            spec.castrationItem -> AccessRights.MANAGE
            spec.pairingItem -> AccessRights.BREED
            else -> null
        }
    }

    // The binder still owns the live data here. Its NORMAL handler detaches it on unload.
    @EventHandler(priority = EventPriority.LOWEST)
    public fun unloading(event: EntitiesUnloadEvent) {
        event.entities.forEach(::savePosition)
    }

    private fun savePosition(entity: Entity) {
        val animal = services.animals().get(entity) ?: return
        if (!animal.profile.allows("ownership")) return
        hatchlings.remove(animal.id)
        flushed.remove(animal.id)
        val owner = owner(animal) ?: return
        store(animal, owner, state(animal)?.name)
    }

    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        if (hatchlings.isNotEmpty()) hatchlings.remove(animal.id)
        val owner = services.taming()?.owner(animal) ?: return
        val now = services.gameTick()
        // A teleport checkpoint can simulate the old position. Recall saves the landing after it verifies the bond.
        if (recalls.moving(animal.id) || !flushDue(flushed[animal.id], now, rules.flushTicks)) return
        flushed[animal.id] = now
        store(animal, owner, state(animal)?.name)
    }

    private fun store(
        animal: Animal,
        owner: UUID,
        name: String?,
        newOwner: Boolean = false,
    ) {
        val index = services.ownerIndex() ?: return
        val where = control.body(animal)?.location
        val entry =
            OwnedAnimal(
                animal.id,
                owner,
                animal.species,
                name,
                where?.world?.uid,
                where?.x ?: 0.0,
                where?.y ?: 0.0,
                where?.z ?: 0.0,
                services.gameTick(),
            )
        if (newOwner) index.put(entry) else index.position(entry)
        reads.put(entry, newOwner)
    }

    private fun owner(animal: Animal): UUID? = services.taming()?.owner(animal)

    private fun countOf(owner: UUID): Int? {
        val pending = hatchlings.values.count { it == owner } + (services.companions()?.reserved(owner) ?: 0)
        return (ownedState(owner) as? OwnerRead.Ready)?.list?.size?.plus(pending)
    }

    private fun animalsIn(
        chunk: Chunk,
        existing: Entity? = null,
    ): Int = chunk.entities.count { it != existing && services.animals().get(it) != null }

    private fun say(
        player: Player,
        key: String,
        values: Map<String, String>,
    ) = player.sendMessage(MiniMessage.miniMessage().deserialize(services.texts().line(key, player, values)))

    private fun state(
        animal: Animal,
        requireSaved: Boolean = false,
    ): OwnershipState? =
        try {
            if (!control.allows(animal, "ownership")) {
                null
            } else {
                control.readData(animal, OwnershipData)
                    ?: if (requireSaved) null else OwnershipState()
            }
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun readRules(snapshot: ContentSnapshot) {
        rules = ownershipRules(snapshot.settings(dataFolder), log)
    }
}

private const val BYPASS = "manimals.ownership.bypass"
private val INTERACTIONS = NamespacedId.of("rp-interactions")
private val GESTURES =
    setOf(
        Material.FEATHER,
        Material.BRUSH,
        Material.SUGAR,
        Material.BOOK,
        Material.IRON_NUGGET,
        Material.BUNDLE,
        Material.CHEST_MINECART,
        Material.STICK,
    )
