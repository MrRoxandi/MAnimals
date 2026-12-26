package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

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
