package dev.roxandi.manimals.core.behavior

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import dev.roxandi.manimals.api.AnimalPathEvent
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.HomeAnchor
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.PathResult
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.core.simulation.LodSettings
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import io.mockk.every
import io.mockk.mockk
import org.bukkit.entity.Mob
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.world.EntitiesUnloadEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.entity.PlayerMock

private const val FOLLOW_OWNER =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              noise: 0
              options:
                - follow: 0.9 ?owner_near(20) & trust > 50
                - wander: 0.2
          follow:
            animation: walk
            after: 5s -> idle
          wander:
            animation: walk
            after: 5s -> idle
    """

/** R-TAME-06: behaviors read the owner and the trust of the animal. */
@Tag("R-TAME-06")
class OwnerBondTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun start(): Pair<BehaviorRig, org.bukkit.entity.Mob> {
        val it = BehaviorRig(mutableMapOf("species/cow.yml" to horse(FOLLOW_OWNER))).also { rig = it }
        assertTrue(!it.load().failed)
        return it to it.spawn("cow", 0.5, 0.5)
    }

    private fun brain(
        it: BehaviorRig,
        body: org.bukkit.entity.Mob,
    ) = checkNotNull(it.behaviors.brain(body))

    private fun following(compiledLegacy: Boolean = false): Triple<BehaviorRig, Mob, PlayerMock> {
        val behavior =
            """
            regions:
              activity:
                initial: stay
                states:
                  stay:
                    goal: stop
                  following:
                    goal: follow{target=owner, distance=3, speed=1.0}
                    transitions:
                      - on: owner_unreachable -> stay
                      - on: owner_leave -> stay
                interrupts:
                  - on: command{name=follow} -> ^following
            """
        val files = mutableMapOf("species/cow.yml" to horse(behavior))
        val rig = BehaviorRig(files, compiledLegacy = compiledLegacy).also { this.rig = it }
        assertFalse(rig.load().failed, rig.logs.toString())
        rig.lod = LodSettings(fullCheck = 1, sleepingCheck = 1)
        val body = rig.spawn("cow", 0.5, 0.5)
        val owner = rig.mock.addPlayer().also { it.teleport(body.location.add(8.0, 0.0, 0.0)) }
        rig.bond = { Bond(owner.uniqueId, 80.0) }
        rig.run()
        follow(rig, body)
        return Triple(rig, body, owner)
    }

    private fun follow(
        rig: BehaviorRig,
        body: Mob,
        region: String = "activity",
    ) {
        val animal = checkNotNull(rig.binder.get(body))
        val ticket = rig.control().enqueuePetCommand(animal, "follow") { true }
        assertTrue(ticket is PetCommandResult.Accepted, ticket.toString())
        rig.run()
        rig.effects.tickGoals()
        assertEquals("$region/following", rig.state(body, region))
        val movement = rig.effects.done.last()
        assertTrue(movement.startsWith("walk"))
        rig.effects.done.clear()
    }

    private fun homePet(): Pair<BehaviorRig, Mob> {
        val graph =
            """
            regions:
              activity:
                initial: stay
                states:
                  stay: {goal: stop}
                  going: {goal: 'move_to{target=home}'}
                interrupts:
                  - on: command{name=home} -> ^going
            """
        val files =
            mutableMapOf(
                "species/cow.yml" to horse(graph),
                "profiles/pet.yml" to "capabilities: {behavior: true, pet: true, ownership: true, taming: true}",
            )
        val rig = BehaviorRig(files).also { this.rig = it }
        assertFalse(rig.load().failed, rig.logs.toString())
        val body = rig.spawn("cow", 0.5, 0.5)
        assertTrue(rig.binder.policies.change(checkNotNull(rig.binder.get(body)), "pet"))
        val animal = checkNotNull(rig.binder.get(body))
        val owner = rig.mock.addPlayer().uniqueId
        rig.bond = { Bond(owner, 10.0) }
        val homes = mockk<Homes>()
        rig.homes = homes
        every { homes.destination(animal.id, owner) } returns HomeAnchor(animal.id, owner, rig.world.uid, 7, 5, 0)
        return rig to body
    }

    private fun goingHome(valid: () -> Boolean): Pair<BehaviorRig, Mob> {
        val (rig, body) = homePet()
        val animal = checkNotNull(rig.binder.get(body))
        val command = rig.control().enqueuePetCommand(animal, "home", valid)
        assertTrue(command is PetCommandResult.Accepted)
        rig.run()
        rig.effects.tickGoals()
        assertEquals("walk 7 0 1.0", rig.effects.done.last())
        return rig to body
    }

    private fun invalidateHomeDecision(invalidate: (BehaviorRig, Brain) -> Unit) {
        val (rig, body) = homePet()
        val brain = brain(rig, body)
        val animal = checkNotNull(rig.binder.get(body))
        val ticket = rig.control().enqueuePetCommand(animal, "home") { true } as PetCommandResult.Accepted
        var interrupted = false
        rig.threads.beforeCompletion = {
            if (!interrupted && ticket.execution == PetCommandExecution.PENDING) {
                interrupted = true
                invalidate(rig, brain)
            }
        }
        rig.run()
        assertTrue(interrupted)
        assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
        assertEquals(null, brain.homeOrder)
        rig.behaviors.awake(brain, true)
        rig.run()
        rig.effects.tickGoals()
        assertFalse(rig.effects.done.any { it.startsWith("walk") })
    }

    @Test
    fun `sleep between decision and entity completion cannot restore the home order`() =
        invalidateHomeDecision { rig, brain -> rig.behaviors.awake(brain, false) }

    @Test
    fun `rebind between decision and entity completion cannot restore the home order`() =
        invalidateHomeDecision { rig, brain ->
            assertFalse(rig.reload(emptyMap()).failed)
            assertSame(brain, brain(rig, brain.body))
        }

    @Test
    fun `home arrival requires the assigned block and releases the order`() {
        val (rig, body) = goingHome { true }
        val outcomes = mutableListOf<PathResult>()
        val manager = rig.mock.pluginManager
        manager.registerEvents(
            object : Listener {
                @EventHandler
                fun path(event: AnimalPathEvent) {
                    outcomes += event.result
                }
            },
            checkNotNull(manager.getPlugin("MAnimals")),
        )
        body.teleport(org.bukkit.Location(rig.world, 6.5, 5.0, 0.5))
        rig.effects.tickGoals()
        assertEquals("walk 7 0 1.0", rig.effects.done.last())
        assertTrue(outcomes.isEmpty())
        body.teleport(org.bukkit.Location(rig.world, 7.5, 5.0, 0.5))
        rig.effects.tickGoals()
        assertTrue(brain(rig, body).inbox.any { it.name == "goal_done" })
        assertEquals(null, brain(rig, body).homeOrder)
        rig.effects.tickGoals()
        assertEquals(listOf(PathResult.Reached), outcomes)
    }

    @Test
    fun `moving a pet during home validation cannot complete the order`() {
        var validate = {}
        val (rig, body) =
            goingHome {
                validate()
                true
            }
        body.teleport(org.bukkit.Location(rig.world, 7.5, 5.0, 0.5))
        validate = { body.teleport(org.bukkit.Location(rig.world, 1.5, 5.0, 0.5)) }
        rig.effects.tickGoals()
        val events = brain(rig, body).inbox
        assertEquals(1, body.location.blockX)
        assertFalse(events.any { it.name == "goal_done" })
        assertEquals(1, events.count { it.name == "goal_failed" })
    }

    @Test
    fun `a personal home goal loses its destination on the next step`() {
        val (rig, body) = goingHome { true }
        rig.homes = null
        rig.effects.tickGoals()
        assertEquals("halt", rig.effects.done.last())
        assertTrue(brain(rig, body).inbox.any { it.name == "goal_failed" })
    }

    @Test
    fun `a movement check that removes the home cannot send a pet to the old destination`() {
        val (rig, body) = goingHome { true }
        val brain = brain(rig, body)
        brain.permits = { _, _ ->
            rig.homes = null
            true
        }
        rig.effects.done.clear()
        repeat(2) { rig.effects.tickGoals() }
        assertFalse(rig.effects.done.any { it.startsWith("walk") })
        assertEquals(1, brain.inbox.count { it.name == "goal_failed" })
        assertEquals(null, brain.homeOrder)
    }

    @Test
    fun `a final movement restriction revoking the order must prevent the next step`() {
        var valid = true
        val (rig, body) = goingHome { valid }
        brain(rig, body).permits = { _, _ ->
            valid = false
            true
        }
        rig.effects.tickGoals()
        assertEquals("halt", rig.effects.done.last())
        assertTrue(brain(rig, body).inbox.any { it.name == "goal_failed" })
    }

    @Test
    fun `a logout inside the final entry check cannot restart a cancelled walk`() {
        val (rig, body, owner) = following()
        val brain = brain(rig, body)
        brain.permits = { _, _ ->
            rig.behaviors.raise(body, BehaviorEvent("owner_leave"))
            owner.disconnect()
            true
        }
        repeat(3) { rig.effects.tickGoals() }
        assertFalse(rig.effects.done.any { it.startsWith("walk") })
        assertEquals(1, brain.inbox.count { it.name == "goal_failed" })
    }

    @Test
    fun `a reload cannot revive an interrupted owner goal with no failure transition`() {
        val behavior =
            """
            regions:
              activity:
                states:
                  following:
                    goal: move_to{target=owner}
            """
        val rig = BehaviorRig(mutableMapOf("species/cow.yml" to horse(behavior))).also { this.rig = it }
        assertFalse(rig.load().failed)
        val body = rig.spawn("cow", 0.5, 0.5)
        val owner = rig.mock.addPlayer().also { it.teleport(body.location.add(8.0, 0.0, 0.0)) }
        rig.bond = { Bond(owner.uniqueId, 80.0) }
        rig.run()
        rig.effects.tickGoals()
        assertTrue(
            rig.effects.done
                .last()
                .startsWith("walk"),
        )
        rig.behaviors.raise(body, BehaviorEvent("owner_leave"))
        rig.effects.done.clear()
        assertFalse(rig.reload(emptyMap()).failed)
        rig.run()
        rig.effects.tickGoals()
        assertFalse(rig.effects.done.any { it.startsWith("walk") })
    }

    @Test
    fun `compatible legacy reload keeps follow without a second load and cancels pending commands`() {
        val (rig, body) = following(compiledLegacy = true)
        val before = brain(rig, body)
        val animal = checkNotNull(rig.binder.get(body))
        val ticket = rig.control().enqueuePetCommand(animal, "follow") { true } as PetCommandResult.Accepted
        assertFalse(rig.reload(emptyMap()).failed)
        assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
        assertSame(before, brain(rig, body))
        assertFalse(before.inbox.any { it.name == "load" })
        rig.run()
        rig.effects.tickGoals()
        assertEquals("activity/following", rig.state(body))
        assertTrue(
            rig.effects.done
                .last()
                .startsWith("walk"),
        )
    }

    @Test
    fun `deferred turns do not consume owner follow patience`() {
        val (rig, body) = following()
        val brain = brain(rig, body)
        val goal = checkNotNull(brain.goal)
        val effects = mockk<PaperEffects>(relaxed = true)
        val paths = mockk<CarrierPaths>()
        every { effects.paths } returns paths
        every { paths.timings } returns null
        var deferred = true
        every { paths.native(any(), any(), any(), any(), any()) } answers {
            if (deferred) PathResult.Deferred else null
        }
        val targets = Targeters({ null }, { BehaviorSettings() })
        val run = GoalRun(goal.run.call, brain, targets, effects, { 0L })
        brain.goal = Movement(run, goal.path, goal.entered)
        repeat(120) { rig.effects.tickGoals() }
        assertEquals(BehaviorStatus.RUNNING, run.status)
        assertTrue(brain.inbox.isEmpty())
        deferred = false
        repeat(100) { rig.effects.tickGoals() }
        assertEquals(BehaviorStatus.RUNNING, run.status)
        rig.effects.tickGoals()
        assertEquals(BehaviorStatus.FAILED, run.status)
        assertEquals(listOf("no_path", "owner_unreachable", "goal_failed"), brain.inbox.map { it.name })
    }

    @Test
    fun `blocked owner follow stops once after consecutive attempts without progress`() {
        val (rig, body, owner) = following()
        repeat(70) { rig.effects.tickGoals() }
        body.teleport(body.location.add(2.0, 0.0, 0.0))
        repeat(70) { rig.effects.tickGoals() }
        assertTrue(rig.effects.done.all { it.startsWith("walk") })
        owner.teleport(body.location.add(9.0, 0.0, 0.0))
        repeat(110) { rig.effects.tickGoals() }
        assertEquals("halt", rig.effects.done.last())
        val expected = listOf("no_path", "owner_unreachable", "goal_failed")
        assertEquals(expected, brain(rig, body).inbox.map { it.name })
        rig.run()
        assertEquals("activity/stay", rig.state(body))
    }

    @Test
    fun `waiting within follow distance resets the stalled route limit`() {
        val (rig, body, owner) = following()
        repeat(70) { rig.effects.tickGoals() }
        owner.teleport(body.location.add(1.0, 0.0, 0.0))
        repeat(110) { rig.effects.tickGoals() }
        assertEquals("halt", rig.effects.done.last())
        rig.effects.done.clear()
        owner.teleport(body.location.add(8.0, 0.0, 0.0))
        repeat(70) { rig.effects.tickGoals() }
        assertEquals(List(70) { "walk 8 0 1.0" }, rig.effects.done)
        assertTrue(brain(rig, body).inbox.isEmpty())
    }

    @Test
    fun `sleep during logout ends follow even if the owner reconnects before the next goal tick`() {
        val (rig, body, owner) = following()
        owner.teleport(body.location.add(150.0, 0.0, 0.0))
        rig.run()
        assertFalse(brain(rig, body).awake)
        assertTrue(owner.disconnect())
        assertTrue(owner.reconnect())
        owner.teleport(body.location.add(8.0, 0.0, 0.0))
        rig.run()
        assertTrue(brain(rig, body).awake)
        rig.effects.tickGoals()
        assertFalse(rig.effects.done.any { it.startsWith("walk") })
        assertEquals("activity/stay", rig.state(body))
        follow(rig, body)
    }

    @Test
    fun `owner leave stops the run before the next decision even after a quick join`() {
        val (rig, body, owner) = following()
        val animal = checkNotNull(rig.binder.get(body))
        owner.disconnect()
        owner.reconnect()
        rig.control().emit(animal, "owner_leave")
        rig.control().emit(animal, "owner_join")
        rig.effects.tickGoals()
        assertEquals(listOf("halt"), rig.effects.done)
        rig.run()
        assertEquals("activity/stay", rig.state(body))
    }

    @Test
    fun `an unloaded follow state cannot restart on rebind even if the owner returned`() {
        val (rig, body, owner) = following()
        EntitiesUnloadEvent(body.chunk, listOf(body)).callEvent()
        assertEquals(null, rig.behaviors.brain(body))
        owner.disconnect()
        owner.reconnect()
        owner.teleport(body.location.add(8.0, 0.0, 0.0))
        EntityAddToWorldEvent(body, rig.world).callEvent()
        assertEquals(listOf("halt"), rig.effects.done)
        rig.run()
        rig.effects.tickGoals()
        assertFalse(rig.effects.done.any { it.startsWith("walk") })
        assertEquals("activity/stay", rig.state(body))
        follow(rig, body)
    }

    @Test
    fun `a restored work follow stays failed through application until a new command reenters it`() {
        val behavior =
            """
            regions:
              activity:
                states:
                  following: {}
              work:
                initial: idle
                states:
                  idle: {}
                  following:
                    goal: follow{target=owner}
                interrupts:
                  - on: command{name=follow} -> ^following
            """
        val rig = BehaviorRig(mutableMapOf("species/cow.yml" to horse(behavior))).also { this.rig = it }
        assertFalse(rig.load().failed, rig.logs.toString())
        val body = rig.spawn("cow", 0.5, 0.5)
        val owner = rig.mock.addPlayer().also { it.teleport(body.location.add(8.0, 0.0, 0.0)) }
        rig.bond = { Bond(owner.uniqueId, 80.0) }
        rig.run()
        follow(rig, body, "work")
        val entered = brain(rig, body).entered.getValue("work/following")
        EntitiesUnloadEvent(body.chunk, listOf(body)).callEvent()
        owner.disconnect()
        rig.clock.advanceTicks(20)
        owner.reconnect()
        owner.teleport(body.location.add(8.0, 0.0, 0.0))
        EntityAddToWorldEvent(body, rig.world).callEvent()
        val restored = brain(rig, body)
        val interrupted = restored.goal
        rig.run()
        rig.effects.tickGoals()
        assertEquals(listOf("halt"), rig.effects.done)
        assertEquals("work/following", rig.state(body, "work"))
        assertSame(interrupted, restored.goal)
        assertEquals(entered + 20, interrupted?.entered)
        assertEquals(interrupted?.entered, restored.entered["work/following"])
        follow(rig, body, "work")
        assertTrue(checkNotNull(restored.goal).entered > entered + 20)
    }

    @Test
    fun `a deeper activity goal takes precedence over owner follow in an earlier region on rebind`() {
        val behavior =
            """
            regions:
              work:
                states:
                  following:
                    goal: follow{target=owner}
              activity:
                states:
                  resting:
                    goal: follow{target=owner}
                    initial: still
                    states:
                      still:
                        goal: stop
            """
        val rig = BehaviorRig(mutableMapOf("species/cow.yml" to horse(behavior))).also { this.rig = it }
        assertFalse(rig.load().failed, rig.logs.toString())
        val body = rig.spawn("cow")
        rig.run()
        assertEquals("activity/resting/still", brain(rig, body).goal?.path)
        rig.binder.release(body)
        rig.binder.bind(body)
        assertFalse(brain(rig, body).inbox.any { it.name == "owner_unreachable" })
        rig.run()
        assertEquals("activity/resting/still", brain(rig, body).goal?.path)
    }

    @Test
    fun `a wild animal has no owner and no trust`() {
        val (it, body) = start()
        it.run(3)
        val brain = brain(it, body)
        assertEquals(0.0, brain.value("trust", emptyList()))
        assertEquals(false, brain.value("owner_online", emptyList()))
        assertEquals(false, brain.value("owner_near", listOf(20.0)))
        assertFalse("activity/follow" in brain.chooseScores())
    }

    @Test
    fun `an owner who is online and near, and the trust, change the choice`() {
        val (it, body) = start()
        val owner = it.mock.addPlayer().also { player -> player.teleport(body.location.add(3.0, 0.0, 0.0)) }
        it.bond = { Bond(owner.uniqueId, 80.0) }
        it.run(3)
        val brain = brain(it, body)
        assertEquals(80.0, brain.value("trust", emptyList()))
        assertEquals(true, brain.value("owner_online", emptyList()))
        assertEquals(true, brain.value("owner_near", listOf(20.0)))
        assertEquals(false, brain.value("owner_near", listOf(1.0)))
        assertTrue("activity/follow" in brain.chooseScores(), brain.chooseScores().toString())
    }

    @Test
    fun `owner movement rechecks region each goal tick and signals unreachable once`() {
        val guard = mockk<ProtectionProvider>()
        var denied = false
        every { guard.regions(any()) } returns emptySet()
        every { guard.allowed(any(), any(), any()) } answers {
            !denied || firstArg<String>() != ProtectionFlags.PET_ENTER
        }
        val behavior =
            """
            regions:
              activity:
                initial: following
                states:
                  following:
                    goal: follow{target=owner}
                    transitions:
                      - on: owner_unreachable -> waiting
                  waiting:
                    goal: stop
            """
        val it = BehaviorRig(mutableMapOf("species/cow.yml" to horse(behavior)), protection = { guard })
        rig = it
        assertTrue(!it.load().failed, it.logs.toString())
        val body = it.spawn("cow", 0.5, 0.5)
        val owner = it.mock.addPlayer().also { player -> player.teleport(body.location.add(6.0, 0.0, 0.0)) }
        it.bond = { Bond(owner.uniqueId, 80.0) }
        it.run(4)
        it.effects.tickGoals()
        assertTrue(
            it.effects.done
                .last()
                .startsWith("walk 6"),
        )
        owner.teleport(body.location.add(8.0, 0.0, 0.0))
        it.effects.tickGoals()
        assertTrue(
            it.effects.done
                .last()
                .startsWith("walk 8"),
        )
        denied = true
        it.effects.done.clear()
        repeat(2) { _ -> it.effects.tickGoals() }
        assertEquals(listOf("halt"), it.effects.done)
        assertEquals(1, brain(it, body).inbox.count { event -> event.name == "owner_unreachable" })
        it.run(4)
        assertEquals("activity/waiting", it.state(body))
        assertEquals(false, brain(it, body).value("owner_near", listOf(10.0)))
    }

    @Test
    fun `explicit follow order loses its target on transfer or disconnect between goal ticks`() {
        val behavior =
            """
            regions:
              activity:
                states:
                  idle: {}
            triggers:
              - { on: petted, do: [ "follow @owner" ] }
            """
        val it = BehaviorRig(mutableMapOf("species/cow.yml" to horse(behavior)))
        rig = it
        assertTrue(!it.load().failed, it.logs.toString())
        val body = it.spawn("cow", 0.5, 0.5)
        val owner = it.mock.addPlayer().also { player -> player.teleport(body.location.add(6.0, 0.0, 0.0)) }
        val next = it.mock.addPlayer().also { player -> player.teleport(body.location.add(9.0, 0.0, 0.0)) }
        it.bond = { Bond(owner.uniqueId, 80.0) }
        it.run()

        fun followThenLose(change: () -> Unit) {
            it.behaviors.raise(body, BehaviorEvent("petted"))
            it.run()
            it.effects.tickGoals()
            val movement = it.effects.done.last()
            assertTrue(movement.startsWith("walk"))
            change()
            it.effects.tickGoals()
            assertEquals("halt", it.effects.done.last())
            assertTrue(brain(it, body).inbox.any { event -> event.name == "owner_unreachable" })
        }
        followThenLose { it.bond = { Bond(next.uniqueId, 80.0) } }
        followThenLose { next.disconnect() }
    }

    @Test
    fun `an owner changing worlds after perception cannot be targeted even without a radius`() {
        val (it, body) = start()
        val owner = it.mock.addPlayer().also { player -> player.teleport(body.location.add(3.0, 0.0, 0.0)) }
        it.bond = { Bond(owner.uniqueId, 80.0) }
        it.run(3)
        val brain = brain(it, body)
        val targeters = Targeters({ null }, { BehaviorSettings() })
        owner.teleport(it.mock.addSimpleWorld("other").spawnLocation)
        assertTrue(targeters.find(brain, "owner", emptyMap(), 0).isEmpty())
        assertTrue(targeters.find(brain, "players", mapOf("owner_only" to true), 0).isEmpty())
    }

    @Test
    fun `an owner who is offline gives no target`() {
        val (it, body) = start()
        it.bond = { Bond(java.util.UUID(9, 9), 80.0) }
        it.run(3)
        val brain = brain(it, body)
        assertEquals(false, brain.value("owner_online", emptyList()))
        assertEquals(80.0, brain.value("trust", emptyList()))
        val targeters =
            Targeters({ null }, {
                dev.roxandi.manimals.core.behavior
                    .BehaviorSettings()
            })
        assertEquals(emptyList<Target>(), targeters.find(brain, "owner", emptyMap(), 0))
        assertEquals(emptyList<Target>(), targeters.find(brain, "players", mapOf("owner_only" to true), 0))
    }

    @Test
    fun `the owner is a target when online and within the radius`() {
        val (it, body) = start()
        val owner = it.mock.addPlayer().also { player -> player.teleport(body.location.add(6.0, 0.0, 0.0)) }
        it.bond = { Bond(owner.uniqueId, 80.0) }
        it.run(3)
        val brain = brain(it, body)
        val targeters = Targeters({ null }, { BehaviorSettings() })
        assertEquals(1, targeters.find(brain, "owner", emptyMap(), 0).size)
        assertEquals(1, targeters.find(brain, "players", mapOf("owner_only" to true, "r" to 10.0), 0).size)
        assertEquals(0, targeters.find(brain, "players", mapOf("owner_only" to true, "r" to 2.0), 0).size)
    }
}
