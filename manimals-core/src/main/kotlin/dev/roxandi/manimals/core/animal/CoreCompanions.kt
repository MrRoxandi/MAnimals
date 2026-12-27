package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalRecallEvent
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.CompanionEntry
import dev.roxandi.manimals.api.CompanionOwnership
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.CompanionStatus
import dev.roxandi.manimals.api.Companions
import dev.roxandi.manimals.api.DematerializationCause
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.OwnershipChanged
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.db.CompanionDeath
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.core.db.PetRow
import dev.roxandi.manimals.core.db.PetState
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Steerable
import org.bukkit.entity.Tameable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.InventoryHolder
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import dev.roxandi.manimals.api.CompanionOutcome as Code

private val PURCHASE = Regex("[a-z0-9._:/-]{1,128}")
private const val REACH_SQUARED = 36.0
private typealias Reply = CompletableFuture<CompanionResult>

/** Paper serializes local admission. No Bukkit handles enter the writer's transaction. */
@Suppress("TooManyFunctions", "ReturnCount")
internal class CoreCompanions(
    private val core: MAnimalsCore,
    private val binder: AnimalBinder,
    private val spawner: CoreSpawner,
    database: Database,
    private val plugin: Plugin,
    private val log: (String) -> Unit,
) : Companions,
    Listener {
    private val ledger = CompanionLedger(core, database, log)
    val identities = CoreIdentities(ledger, this)
    private val codec = IndividualCodec()
    private val bodies = core.companionBodies
    private val ownership get() = core.ownership() as? CompanionOwnership

    // Keep dismissal guarded through synchronous callbacks until ledger.pending takes over.
    private val checking = mutableMapOf<UUID, Boolean>()
    private val activating = ConcurrentHashMap.newKeySet<Activation>()
    val ready: Boolean get() = ledger.ready

    fun pendingProducts(id: UUID) = ledger.pending[id]?.products

    fun assigned(id: UUID) {
        ledger.pending[id]?.assigned = true
    }

    fun close() {
        HandlerList.unregisterAll(this)
        ledger.close()
        identities.close()
    }

    override fun managed(animal: UUID): Boolean = ledger.rows.containsKey(animal) || ledger.pending.containsKey(animal)

    fun busy(id: UUID): Boolean = ledger.pending.containsKey(id)

    override fun changing(id: UUID): Boolean = dismissing(id) || busy(id) || ledger.rows[id]?.state == PetState.PENDING

    fun dismissing(id: UUID): Boolean =
        checking[id] == true ||
            ledger.pending[id]?.let { it.before != null && it.next.state == PetState.DISMISSED } == true

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun interacting(event: PlayerInteractEntityEvent) {
        if (checking.isEmpty() && ledger.pending.isEmpty()) return
        val animal = binder.get(event.rightClicked) ?: return
        if (dismissing(animal.id)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun targeted(event: PlayerInteractAtEntityEvent) = interacting(event)

    fun nativeLead(
        animal: Individual,
        body: Entity,
        player: Player,
    ): Boolean {
        val row = ledger.rows[animal.id]
        val policy = animal.profile
        val owner = core.taming()?.owner(animal)
        if (!row.allowsLead(animal, body, player, owner)) return false
        val actor = identities.session(player.uniqueId)
        val at = body.location
        return player.canHandle(animal.id, body) &&
            core.profiles().permits(policy, ProfileAction.CHANGE, at) &&
            core.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) == true &&
            actor.allows(animal.id, AccessRights.MANAGE) && actor.current() &&
            core.taming()?.owner(animal) == owner && binder.current(animal) === policy &&
            ledger.rows[animal.id] == row && !changing(animal.id) &&
            player.canHandle(animal.id, body) && body.location == at
    }

    private fun Player.canHandle(
        id: UUID,
        body: Entity,
    ): Boolean = current() && binder.activeBody(id) === body && body.isValid && !body.isDead && body.world == world

    override fun reserved(owner: UUID): Int = ledger.pending.values.count { it.newSlot && it.next.owner == owner }

    override fun reserved(
        owner: UUID,
        animal: UUID,
    ): Boolean = ledger.pending[animal]?.let { it.newSlot && it.next.owner == owner } == true

    fun accepts(
        data: Individual,
        entity: Entity,
    ): Boolean {
        // A preloaded owned body can arrive before the writer has read the collection.
        if (data.awaitingCollection(this)) {
            ledger.loaded.thenAccept { ready ->
                if (ready && !ledger.closed) {
                    core.scheduler.runOnEntity(entity) {
                        if (!ledger.closed && entity.isValid) binder.bind(entity)
                    }
                }
            }
            return false
        }
        val change = ledger.pending[data.id]
        val row = change?.next?.takeIf { it.body != null } ?: ledger.rows[data.id] ?: return true
        // A reservation does not rewrite the source PDC. Only the binder's assignment commits the new bond.
        val source = change?.takeIf { !it.assigned && it.sourceProfile != null }
        val profile = source?.sourceProfile ?: row.profile
        if (!row.matches(data, entity, profile)) return false
        val previous = if (source == null) row.owner else source.expectedOwner
        val bond = Assignment(core, previous, row.owner, data.profile)
        return runCatching { bond.apply(data, entity as Mob) != null }.getOrDefault(false)
    }

    override fun getOwned(owner: UUID): CompletionStage<CompanionRead> {
        val result = CompletableFuture<CompanionRead>()
        val stage = ledger.watch(result, CompanionRead.Unavailable)
        if (ledger.closed) return stage
        if (ledger.ready) {
            readOwned(owner, result)
        } else {
            ledger.loaded.thenAccept { ready ->
                if (ready) {
                    core.scheduler.runGlobal { if (!ledger.closed) readOwned(owner, result) }
                } else {
                    result.complete(CompanionRead.Unavailable)
                }
            }
        }
        return stage
    }

    private fun readOwned(
        owner: UUID,
        result: CompletableFuture<CompanionRead>,
    ) {
        val reads = core.ownership()?.getOwned(owner)
        if (reads == null) {
            result.complete(CompanionRead.Unavailable)
        } else {
            reads.whenComplete { read, failure ->
                if (failure != null || read !is OwnerRead.Ready) {
                    result.complete(CompanionRead.Unavailable)
                } else {
                    ledger.sql({ ledger.table.owned(owner) }) { reply ->
                        val current = records(owner)
                        val rows = reply.getOrNull()
                        result.complete(
                            if (rows == null || current == null || ledger.deaths.unconfirmed(owner, rows)) {
                                CompanionRead.Unavailable
                            } else {
                                CompanionRead.Ready(rows.map { entry(it, current.find { r -> r.entry.id == it.id }) })
                            },
                        )
                    }
                }
            }
        }
    }

    private fun entry(
        row: PetRow,
        record: OwnerRecord?,
    ): CompanionEntry {
        val status =
            when {
                busy(row.id) || row.state == PetState.PENDING || ledger.rows[row.id]?.state == PetState.PENDING -> {
                    CompanionStatus.PENDING
                }

                row.state == PetState.DECEASED -> {
                    CompanionStatus.DECEASED
                }

                record == null -> {
                    CompanionStatus.UNKNOWN
                }

                row.state == PetState.RECOVERING && row.ready > core.gameTick() -> {
                    CompanionStatus.RECOVERING
                }

                row.state != PetState.ACTIVE -> {
                    CompanionStatus.DISMISSED
                }

                record.status == OwnerStatus.ACTIVE -> {
                    if (atHome(row)) CompanionStatus.AT_HOME else CompanionStatus.ACTIVE
                }

                record.status == OwnerStatus.UNLOADED -> {
                    CompanionStatus.UNLOADED
                }

                else -> {
                    CompanionStatus.UNKNOWN
                }
            }
        return CompanionEntry(row.id, row.owner, row.species, row.profile, status, row.revision, row.ready, row.variant)
    }

    private fun atHome(row: PetRow): Boolean {
        if (core.scheduler.independentRegions || ledger.rows[row.id] != row) return false
        val home = core.homes()?.destination(row.id, row.owner) ?: return false
        val live = binder.loaded(row.id) ?: return false
        val body = binder.bodyOf(live) ?: return false
        val at = body.location
        return body.uniqueId == row.body && live.profile.id == row.profile && home.world == at.world.uid &&
            home.x == at.blockX && home.y == at.blockY && home.z == at.blockZ
    }

    private fun records(owner: UUID): List<OwnerRecord>? =
        (core.ownership()?.ownedState(owner) as? OwnerRead.Ready)?.list

    private fun Player.current(): Boolean =
        core.scheduler.owns(this) && isOnline && isValid && !isDead && server.getPlayer(uniqueId) === this &&
            hasPermission("manimals.animals")

    private fun profile(row: PetRow): AnimalProfile? =
        core.profiles().resolve(row.profile, row.species)?.takeIf {
            it.maxActivePerOwner != null && it.allows("pet") && it.allows("ownership") && it.allows("taming")
        }

    private fun request(
        id: UUID,
        player: Player,
        dismissal: Boolean = false,
        run: (Reply, CoreIdentities.Session) -> Unit,
    ): CompletionStage<CompanionResult> {
        val result = Reply()
        val stage = ledger.watch(result, CompanionResult(Code.UNCERTAIN, id))
        val actor = identities.session(player.uniqueId)
        val unavailable = ledger.closed || !ledger.ready || ownership == null
        if (unavailable || core.scheduler.independentRegions || core.ownerIndex()?.available() != true) {
            result.fail(id, Code.UNAVAILABLE)
        } else if (!actor.allows(id)) {
            result.fail(id, Code.DENIED)
        } else if (ledger.rows[id]?.state == PetState.PENDING) {
            result.fail(id, Code.UNCERTAIN)
        } else if (ledger.pending.containsKey(id) || checking.putIfAbsent(id, dismissal) != null) {
            result.fail(id, Code.BUSY)
        } else {
            try {
                result.guarded(id) { run(result, actor) }
            } finally {
                checking.remove(id)
            }
        }
        return stage
    }

    private fun Reply.guarded(
        id: UUID,
        run: () -> Unit,
    ) {
        runCatching(run).onFailure {
            log("Cannot prepare companion $id: $it")
            fail(id, Code.UNAVAILABLE)
        }
    }

    private fun quota(
        player: Player,
        policy: AnimalProfile,
        newSlot: Boolean,
        activate: Boolean,
    ): Code? {
        if (!player.current()) return Code.DENIED
        val owner = player.uniqueId
        val entries = records(owner) ?: return Code.UNAVAILABLE
        if (newSlot && entries.size + reserved(owner) >= checkNotNull(core.ownership()).limit(player)) {
            return Code.COLLECTION_LIMIT
        }
        if (activate && ledger.occupied(owner) >= checkNotNull(policy.maxActivePerOwner)) return Code.ACTIVE_LIMIT
        return null
    }

    override fun grant(
        player: Player,
        species: NamespacedId,
        profile: String,
        key: String,
    ): CompletionStage<CompanionResult> = grantIf(player, species, profile, key) { true }

    fun grantIf(
        player: Player,
        species: NamespacedId,
        profile: String,
        key: String,
        authorized: () -> Boolean,
    ): CompletionStage<CompanionResult> {
        val id = UUID.randomUUID()
        return request(id, player) { reply, actor ->
            if (!PURCHASE.matches(key) || !player.current()) return@request reply.fail(id, Code.DENIED)
            if (actor.denied) return@request reply.fail(id, Code.DENIED)
            val row = PetRow(id, player.uniqueId, species, profile, key = key, character = actor.character)
            ledger.rows.values
                .find { it.key == key }
                ?.let {
                    val code = it.replay(row)
                    return@request reply.fail(if (code == Code.CONFLICT) id else it.id, code)
                }
            if (ledger.pending.values.any { it.next.key == key }) return@request reply.fail(id, Code.BUSY)
            val policy = profile(row)?.takeIf { it.allowRecall } ?: return@request reply.fail(id, Code.DENIED)
            quota(player, policy, true, false)?.let { return@request reply.fail(id, it) }
            val spec = checkNotNull(core.species().get(species))
            val assign = Assignment(core, null, row.owner, policy)
            val (data, body) = checkNotNull(spawner.prepare(spec, player.location, bodies, id, assign::apply))
            val entry = OwnedAnimal(id, row.owner, species, null, null, 0.0, 0.0, 0.0, core.gameTick())
            val change =
                PetChange(null, row.copy(variant = data.variant), true, bodies.save(body), entry, confirmed = {
                    ownership?.inactive(entry)
                    OwnershipChanged(id, null, row.owner).callEvent()
                }) {
                    if (!authorized()) return@PetChange Code.DENIED
                    if (!player.current() || profile(row) !== policy) return@PetChange Code.STALE
                    if (fits(player) && actor.current()) Code.OK else Code.STALE
                }
            ledger.reserve(change, reply)
        }
    }

    private fun fits(player: Player): Boolean {
        val count = records(player.uniqueId)?.size ?: return false
        return count + reserved(player.uniqueId) <= checkNotNull(core.ownership()).limit(player)
    }

    override fun activate(
        player: Player,
        animal: UUID,
    ): CompletionStage<CompanionResult> =
        request(animal, player) { reply, actor ->
            val row = ledger.rows[animal]
            if (row == null || row.owner != player.uniqueId) {
                return@request reply.fail(animal, Code.DENIED)
            }
            if (binder.binding(animal) != null) return@request reply.fail(animal, Code.BUSY)
            if (row.state.occupies()) return@request reply.fail(animal, Code.UNLOADED)
            if (row.state == PetState.DECEASED) return@request reply.fail(animal, Code.DENIED)
            if (core.gameTick() < row.ready) return@request reply.fail(animal, Code.COOLDOWN)
            val policy = profile(row)?.takeIf { it.allowRecall } ?: return@request reply.fail(animal, Code.DENIED)
            val record =
                records(row.owner)?.find { it.entry.id == animal }
                    ?: return@request reply.fail(animal, Code.UNAVAILABLE)
            val attempt = Activation(player, row, policy, record, actor)
            activating.add(attempt)
            reply.whenComplete { _, _ -> activating.remove(attempt) }
            attempt.invalid()?.let { return@request reply.fail(animal, it) }
            ledger.sql({ checkNotNull(ledger.table.data(animal)) }) { read ->
                reply.guarded(animal) { attempt.start(read.getOrThrow(), reply) }
            }
        }

    private inner class Activation(
        val player: Player,
        val row: PetRow,
        val policy: AnimalProfile,
        val record: OwnerRecord,
        val actor: CoreIdentities.Session,
    ) {
        val id = row.id
        val origin = player.location

        private fun observation() = records(row.owner)?.find { it.entry.id == id }

        fun invalid(reserved: Boolean = false): Code? {
            if (this !in activating || !player.current() || !actor.current()) return Code.STALE
            if (player.location != origin || profile(row) !== policy) return Code.STALE
            if (ledger.rows[id] !== row || binder.binding(id) != null ||
                core.ownerIndex()?.available() != true
            ) {
                return Code.STALE
            }
            if (observation()?.revision != record.revision) return Code.STALE
            if (!reserved && ledger.pending.containsKey(id)) return Code.BUSY
            return if (reserved) null else quota(player, policy, false, true)
        }

        fun start(
            bytes: ByteArray,
            reply: Reply,
        ) {
            invalid()?.let { return reply.fail(id, it) }
            val body = bodies.load(bytes, origin)
            val data = checkNotNull(codec.read(body.persistentDataContainer))
            check(
                data.id == id && data.profile.id == row.profile && data.species == row.species &&
                    data.variant == row.variant,
            )
            val animal = data.copy(profile = policy)
            checkNotNull(Assignment(core, row.owner, row.owner, policy).apply(animal, body))
            val at = ownership?.landing(player, body, animal) ?: return reply.fail(id, Code.UNSAFE)
            if (!visible(animal, body)) return reply.fail(id, Code.UNAVAILABLE)
            val next = row.copy(state = PetState.ACTIVE, body = body.uniqueId, revision = row.revision + 1, ready = 0)
            invalid()?.let { return reply.fail(id, it) }
            ledger.reserve(PetChange(row, next, false) { place(animal, body, at) }, reply)
        }

        private fun visible(
            data: Individual,
            body: Mob,
        ) = !body.isCarrier || core.modelReadiness().check(data, row.owner) == ModelStatus.READY

        private fun ownerReady(
            body: Mob,
            at: Location,
        ): Boolean {
            val live = binder.loaded(id) ?: return false
            return player.current() && actor.allows(id) && ownership?.landing(player, body, live) == at &&
                core.profiles().permits(policy, ProfileAction.VISIBILITY, at) &&
                visible(live, body) && actor.current() && player.current() && player.location == origin &&
                this in activating && body.free() && body.world == at.world && body.location.distanceSquared(at) == 0.0
        }

        private fun drawn(
            data: Individual,
            body: Mob,
            at: Location,
        ) = !body.isCarrier ||
            (
                core.access.admit(data, at) == ModelStatus.READY && player.eligibleViewer() &&
                    binder.readyForAdmission(data, body)
            )

        private fun PetChange.ours(body: Mob): Boolean {
            val live = binder.loaded(id) ?: return false
            val saved = codec.read(body.persistentDataContainer) ?: return false
            return ledger.pending[id] === this && binder.activeBody(id) === body &&
                core.taming()?.owner(live) == row.owner && saved.id == id && accepts(saved, body)
        }

        private fun PetChange.confirm(
            data: Individual,
            body: Mob,
            at: Location,
        ): Boolean {
            val ready = drawn(data, body, at) && ownerReady(body, at)
            check(ours(body)) { "Unconfirmed companion binding for $id" }
            val active = observation()?.status == OwnerStatus.ACTIVE && core.ownerIndex()?.available() == true
            val current = ledger.rows[id] === row && profile(row) === policy
            if (ready && active && current) return true
            binder.release(body, DematerializationCause.REMOVE)
            val saved = codec.read(body.persistentDataContainer)
            check(binder.binding(id) == null && saved?.id == id && accepts(saved, body))
            restoreInactive = inactiveAfterRelease(row, record.revision)
            return false
        }

        private fun PetChange.place(
            data: Individual,
            body: Mob,
            at: Location,
        ): Code {
            fun safe(): Boolean =
                ownership?.landing(player, body, data) == at && visible(data, body) && invalid(true) == null
            if (invalid(true) != null || !safe()) return Code.STALE
            val event = AnimalRecallEvent(data, row.owner, row.owner, at.world.uid, at.x, at.y, at.z)
            if (!event.callEvent()) return Code.CANCELLED
            if (!safe()) return Code.STALE

            val admitted =
                deliverOnAdmission {
                    spawner.activate(data, body, at, bodies, ::safe) { confirm(data, body, at) }
                }
            if (!admitted) return Code.CANCELLED
            return placed(body)
        }

        private fun placed(body: Mob): Code {
            val live = binder.loaded(id) ?: return Code.UNCERTAIN
            return if (binder.bodyOf(live) === body && body.isValid && core.taming()?.owner(live) == row.owner) {
                Code.OK
            } else {
                Code.UNCERTAIN
            }
        }
    }

    override fun recall(
        player: Player,
        animal: UUID,
    ): CompletionStage<CompanionResult> =
        request(animal, player) { reply, _ ->
            val row = ledger.rows[animal]
            if (!player.current() || row?.owner != player.uniqueId) {
                return@request reply.fail(animal, Code.DENIED)
            }
            if (row.state != PetState.ACTIVE) return@request reply.fail(animal, Code.UNLOADED)
            checkNotNull(core.ownership()).recall(animal, player) {
                reply.complete(CompanionResult(if (it == RecallResult.RECALLED) Code.OK else Code.DENIED, animal, it))
            }
        }

    override fun adopt(
        player: Player,
        animal: UUID,
        profile: String,
    ): CompletionStage<CompanionResult> =
        request(animal, player) { reply, actor -> assign(player, animal, player, profile, reply, actor) }

    override fun transfer(
        player: Player,
        animal: UUID,
        recipient: Player,
    ): CompletionStage<CompanionResult> =
        request(animal, player) { reply, actor -> assign(player, animal, recipient, null, reply, actor) }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun assign(
        player: Player,
        id: UUID,
        recipient: Player,
        target: String?,
        reply: Reply,
        actor: CoreIdentities.Session,
    ) {
        val old = ledger.rows[id]
        val adoption = target != null
        if (adoption != (old == null) || !player.current()) return reply.fail(id, Code.DENIED)
        val animal = binder.loaded(id) ?: return reply.fail(id, Code.UNLOADED)
        val body = checkNotNull(binder.bodyOf(animal))
        val binding = binder.binding(id)
        val owner = core.taming()?.owner(animal)
        val recipientId = recipient.uniqueId
        val receiver = if (adoption) actor else identities.session(recipientId)
        val newSlot = owner != recipientId
        if (newSlot && receiver.denied) return reply.fail(id, Code.DENIED)
        val previous = records(player.uniqueId)?.find { it.entry.id == id }
        val adoptable = animal.profile.allowAdoption && adoption && (body as? Tameable)?.isTamed != true
        if (owner == null && !adoptable) {
            return reply.fail(id, Code.DENIED)
        }
        if (owner != null &&
            (owner != player.uniqueId || previous?.status != OwnerStatus.ACTIVE)
        ) {
            return reply.fail(id, Code.DENIED)
        }
        if (old != null && !old.matches(owner, recipientId, body)) {
            return reply.fail(id, Code.DENIED)
        }
        val base = old ?: PetRow(id, recipientId, animal.species, checkNotNull(target), animal.variant)
        val next =
            base.copy(
                owner = recipientId,
                character = if (newSlot) receiver.character else base.character,
                body = body.uniqueId,
                revision = base.revision + 1,
                state = PetState.ACTIVE,
            )
        val policy = profile(next)?.takeIf { it.allowRecall } ?: return reply.fail(id, Code.DENIED)

        fun valid(destination: Boolean = false): Boolean {
            val here = body.location
            val profiles = core.profiles()
            if (!profiles.permits(animal.profile, ProfileAction.CHANGE, here)) return false
            if (core.protection()?.allowed(ProtectionFlags.PET_ENTER, here.clone(), recipient) == false) return false
            if (destination && !profiles.permits(policy, ProfileAction.CHANGE, here)) return false
            if (destination && !profiles.permits(policy, ProfileAction.ENTER, here)) return false
            return body.location == here && player.current() && recipient.current() && !core.isStoring(id) &&
                body.free() &&
                body.world == player.world && body.location.distanceSquared(player.location) <= REACH_SQUARED &&
                binder.binding(id) === binding && binder.current(animal) === animal.profile &&
                profile(next) === policy && core.ownerIndex()?.available() == true &&
                (!adoptable || (body as? Tameable)?.isTamed != true) &&
                core.taming()?.owner(animal) == owner && (!newSlot || fits(recipient)) &&
                records(player.uniqueId)?.find { it.entry.id == id }?.revision == previous?.revision &&
                actor.current() && receiver.current()
        }
        if (!valid()) return reply.fail(id, Code.STALE)
        // A location veto can synchronously claim the last slot for another animal.
        quota(recipient, policy, newSlot, true)?.let { return reply.fail(id, it) }
        val edit = Assignment(core, owner, recipientId, policy)
        val change =
            PetChange(old, next, newSlot, sourceProfile = animal.profile.id, confirmed = {
                if (newSlot) OwnershipChanged(id, owner, recipientId).callEvent()
            }) {
                if (!valid()) return@PetChange Code.STALE
                if (newSlot &&
                    !AnimalTameEvent(animal, recipientId, if (adoption) "adopt" else "transfer").callEvent()
                ) {
                    return@PetChange Code.CANCELLED
                }
                if (!valid()) return@PetChange Code.STALE
                val changed =
                    binder.assign(animal, policy.id) {
                        if (!valid(destination = true)) return@assign null
                        edit.apply(it, body)
                    }
                if (!changed) return@PetChange Code.STALE
                if (!adoption && binder.binding(id) === binding) {
                    val current = binder.loaded(id)
                    if (current != null && current.profile === policy && core.taming()?.owner(current) == recipientId) {
                        AnimalOwnershipTransfer(current, checkNotNull(owner), recipientId).callEvent()
                    }
                }
                Code.OK
            }
        ledger.reserve(change, reply)
    }

    // Capture the release revision before listeners or a new binding can supersede it during SQL confirmation.
    private fun inactiveAfterRelease(
        row: PetRow,
        previous: Long?,
    ): (() -> Unit)? {
        fun observation() = records(row.owner)?.find { it.entry.id == row.id }
        val detached = observation() ?: return null
        if (detached.status != OwnerStatus.UNLOADED || detached.revision == previous) return null
        return {
            if (binder.binding(row.id) == null && observation() == detached) ownership?.inactive(detached.entry)
        }
    }

    override fun dismiss(
        player: Player,
        animal: UUID,
    ): CompletionStage<CompanionResult> =
        request(animal, player, dismissal = true) { reply, actor -> dismiss(player, animal, false, reply, actor) }

    private fun dismiss(
        player: Player,
        id: UUID,
        departure: Boolean,
        reply: Reply,
        actor: CoreIdentities.Session,
    ) {
        val row = ledger.rows[id]
        if (row?.owner != player.uniqueId || row.state != PetState.ACTIVE) {
            return reply.fail(id, Code.DENIED)
        }
        val live = binder.loaded(id) ?: return reply.fail(id, Code.UNLOADED)
        val body = checkNotNull(binder.bodyOf(live))
        if (!departure && !player.current()) return reply.fail(id, Code.DENIED)
        val attempt = Dismissal(row, live, body, actor)
        if (!attempt.allowed()) return reply.fail(id, Code.DENIED)
        binder.save(body)
        val revision = records(row.owner)?.find { it.entry.id == id }?.revision
        val saved = binder.individualOf(live) ?: return reply.fail(id, Code.STALE)
        if (!attempt.allowed()) return reply.fail(id, Code.STALE)
        val bytes = bodies.save(body)
        val next = row.copy(body = null, state = PetState.DISMISSED, revision = row.revision + 1)
        var inactive: (() -> Unit)? = null
        ledger.reserve(
            PetChange(row, next, false, bytes, confirmed = { inactive?.invoke() }) {
                val valid = if (departure) departed(player) else attempt.current(player, revision)
                if (!valid || !attempt.allowed() || binder.individualOf(live) !== saved) return@PetChange Code.STALE
                binder.dismiss(body)
                inactive = inactiveAfterRelease(row, revision)
                Code.OK
            },
            reply,
        )
    }

    private inner class Dismissal(
        val row: PetRow,
        val live: Individual,
        val body: Mob,
        val actor: CoreIdentities.Session,
    ) {
        val binding = binder.binding(row.id)
        val cargo = (body as? InventoryHolder)?.inventory?.contents?.map { it?.clone() }
        val equipment =
            EquipmentSlot.entries.filter(body::canUseEquipmentSlot).associateWith {
                body.equipment.getItem(it).clone()
            }
        val saddle = (body as? Steerable)?.hasSaddle()
        val health = body.health

        fun allowed(): Boolean =
            core.profiles().permits(live.profile, ProfileAction.CHANGE, body.location) &&
                body.free() && !core.isStoring(row.id) && binder.binding(row.id) === binding &&
                profile(row) === live.profile && core.taming()?.owner(live) == row.owner &&
                cargo == (body as? InventoryHolder)?.inventory?.contents?.asList() && body.health == health &&
                actor.current() && saddle == (body as? Steerable)?.hasSaddle() &&
                equipment.all { (slot, item) -> item == body.equipment.getItem(slot) }

        fun current(
            player: Player,
            revision: Long?,
        ): Boolean =
            player.current() && revision != null &&
                records(row.owner)?.find { it.entry.id == row.id }?.revision == revision
    }

    private fun departed(player: Player): Boolean {
        val online = plugin.server.getPlayer(player.uniqueId)
        return online == null || (online === player && !player.isOnline)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun leaving(event: PlayerQuitEvent) {
        activating.removeIf { it.player === event.player }
        departures(event.player, true)
    }

    @EventHandler
    fun travel(event: PlayerChangedWorldEvent) {
        departures(event.player, false)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun traveled(event: PlayerTeleportEvent) {
        val player = event.player
        val to = event.to.clone()
        val snapshot = core.snapshot()
        if (snapshot?.recallOnTravel != true || event.from.world != to.world || core.scheduler.independentRegions) {
            return
        }
        records(player.uniqueId).orEmpty().filter { it.status == OwnerStatus.ACTIVE }.forEach {
            followTravel(player, to, it)
        }
    }

    private fun followTravel(
        player: Player,
        to: Location,
        selected: OwnerRecord,
    ) {
        val id = selected.entry.id
        val row = ledger.rows[id]
        if (row?.owner != player.uniqueId || row.state != PetState.ACTIVE || changing(id)) return
        val binding = binder.binding(id) ?: return
        val revision = core.revision
        val actor = identities.session(player.uniqueId)
        if (!actor.allows(id)) return
        core.scheduler.runOnEntityLater(player, 1) {
            if (core.revision != revision || !player.current() || player.location != to) return@runOnEntityLater
            if (selected !in records(player.uniqueId).orEmpty()) return@runOnEntityLater
            if (!actor.current()) return@runOnEntityLater
            if (ledger.rows[id] === row && binder.binding(id) === binding && !changing(id)) recall(player, id)
        }
    }

    private fun departures(
        player: Player,
        quit: Boolean,
    ) {
        ledger.rows.values.filter { it.owner == player.uniqueId && it.state == PetState.ACTIVE }.forEach { row ->
            if (profile(row)?.dismissOnDeparture == true) {
                request(row.id, player, dismissal = true) { reply, actor ->
                    dismiss(player, row.id, quit, reply, actor)
                }.thenAccept {
                    if (it.outcome != Code.OK) log("Companion ${row.id} remained reserved: ${it.outcome}")
                }
            }
        }
    }

    fun death(
        data: Individual,
        entity: Entity,
    ) {
        val id = data.id
        if (binder.bodyOf(data) !== entity) return
        val interrupted = ledger.pending[id]
        val row = interrupted?.boundDestination(entity) ?: ledger.rows[id]
        if (row == null) {
            // A death before promotion still belongs to the source animal's ordinary cleanup.
            ledger.pending.remove(id)?.let(ledger::rollback)
            return
        }
        if (!row.matches(data, entity, row.profile) || row.variant != data.variant) {
            log("Ignoring mismatched companion death for $id")
            return
        }
        ledger.pending.remove(id)
        val death = deathRecord(row, interrupted?.pending, data, entity.location)
        ledger.deaths.record(death) {
            if (death.next.state == PetState.DECEASED) {
                (core.ownership() as? OwnershipLifecycle)?.detached(id, OwnerStatus.DECEASED)
            } else if (death.snapshot != null) {
                records(row.owner)?.find { it.entry.id == id }?.let { ownership?.inactive(it.entry) }
            }
        }
    }

    // A transfer changes the bond at assignment; an activation binds the new body before SQL confirmation.
    private fun PetChange.boundDestination(entity: Entity): PetRow? =
        if (assigned || (sourceProfile == null && next.body == entity.uniqueId)) {
            next.copy(revision = next.revision + 1)
        } else {
            null
        }

    private fun deathRecord(
        row: PetRow,
        reservation: PetRow?,
        data: Individual,
        at: Location,
    ): CompanionDeath {
        val policy = core.profiles().resolve(row.profile, row.species)?.takeIf { it.maxActivePerOwner != null }
        if (policy == null) log("Companion ${row.id} pending: no death policy for ${row.species}/${row.profile}")
        val cooldown = policy?.recoveryTicks
        val bytes = cooldown?.let { recovery(data, at) }
        val status =
            when {
                policy == null -> PetState.PENDING
                cooldown == null -> PetState.DECEASED
                bytes == null -> PetState.PENDING
                else -> PetState.RECOVERING
            }
        return CompanionDeath(row, reservation, status, core.gameTick() + (cooldown ?: 0), bytes)
    }

    private fun recovery(
        data: Individual,
        at: Location,
    ): ByteArray? =
        runCatching {
            val copy = spawner.emptyBody(checkNotNull(core.species().get(data.species)), at, bodies)
            codec.write(copy.persistentDataContainer, data.copy(deathCause = null, seenAt = core.gameTick()))
            bodies.save(copy)
        }.onFailure { log("Companion recovery snapshot failed for ${data.id}: $it") }.getOrNull()
}

// The bond is in PDC, but only SQL can distinguish an owned animal from a registered companion.
internal fun Individual.awaitingCollection(service: CoreCompanions?): Boolean =
    service?.ready != true && profile.id != "legacy" && NamespacedId.of("taming") in sections

internal fun Individual.admitted(
    entity: Entity,
    service: CoreCompanions?,
): Boolean = service?.accepts(this, entity) ?: !awaitingCollection(null)

private fun Reply.fail(
    id: UUID,
    outcome: Code,
) {
    complete(CompanionResult(outcome, id))
}

private fun Mob.free() = isValid && !isDead && !isLeashed && !isInsideVehicle && passengers.isEmpty()

private fun PetRow?.allowsLead(
    animal: Individual,
    entity: Entity,
    player: Player,
    bonded: UUID?,
): Boolean {
    val rp = animal.profile.allows("rp-interactions")
    if (this == null) return rp
    return (rp || owner == player.uniqueId) && owner == bonded && animal.profile.allows("pet") &&
        matches(animal, entity, profile)
}

private fun PetRow.matches(
    data: Individual,
    entity: Entity,
    expectedProfile: String,
) = body == entity.uniqueId && state.occupies() && expectedProfile == data.profile.id && species == data.species

private fun PetRow.matches(
    previous: UUID?,
    recipient: UUID,
    mob: Mob,
) = owner == previous && owner != recipient && body == mob.uniqueId

private fun PetRow.replay(request: PetRow): Code =
    when {
        buyer != request.owner || species != request.species || profile != request.profile -> Code.CONFLICT
        buyerCharacter != null && buyerCharacter != request.character -> Code.CONFLICT
        state == PetState.PENDING -> Code.UNCERTAIN
        else -> Code.REPLAYED
    }
