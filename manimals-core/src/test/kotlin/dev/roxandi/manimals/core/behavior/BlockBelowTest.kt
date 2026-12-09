package dev.roxandi.manimals.core.behavior

import org.bukkit.Material
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val GRAZING =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              noise: 0
              options:
                - graze: 0.3 + need(hunger) * 1.2 ?block_below in [grass_block]
                - seek_food: need(hunger) ?!(block_below in [grass_block])
                - wander: 0.2
          wander:
            animation: walk
            after: 5s -> idle
          seek_food:
            animation: walk
            after: 5s -> idle
          graze:
            animation: graze
            after: 20s -> idle
    """

/** The choices of a grazer on grass: `block_below` is the block under its feet, and no need is a choice's error. */
class BlockBelowTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun scoresOn(block: Material): Map<String, Double> {
        val it = BehaviorRig(mutableMapOf("species/cow.yml" to horse(GRAZING))).also { rig = it }
        val report = it.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        it.world.getBlockAt(0, 4, 0).type = block
        val body = it.spawn("cow", 0.5, 0.5)
        it.run(3)
        return checkNotNull(it.behaviors.brain(body)).chooseScores()
    }

    @Test
    fun `a grazer standing on grass has graze among its choices, with no needs yet`() {
        val scores = scoresOn(Material.GRASS_BLOCK)
        assertTrue("activity/graze" in scores, scores.toString())
        assertFalse("activity/seek_food" in scores, scores.toString())
    }

    @Test
    fun `a grazer standing on stone does not graze`() {
        val scores = scoresOn(Material.STONE)
        assertFalse("activity/graze" in scores, scores.toString())
        assertTrue("activity/wander" in scores, scores.toString())
    }
}
