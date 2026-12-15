package dev.roxandi.manimals.core.behavior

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
