package dev.roxandi.manimals.core.behavior

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val HOLDING =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              noise: 0
              options:
                - follow: 0.5 ?CONDITION
                - wander: 0.2
          follow:
            animation: walk
            after: 10t -> idle
          wander:
            animation: walk
            after: 10t -> idle
    """

/** `holding(#grain)` looks at the hands of the players around: a player with wheat in hand calls the animal. */
@Tag("R-PRD-01")
class HoldingTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun scores(
        condition: String,
        item: Material,
    ): Map<String, Double> {
        val rig =
            BehaviorRig(
                mutableMapOf(
                    "species/cow.yml" to horse(HOLDING.replace("CONDITION", condition)),
                    "tags/items.yml" to "grain: [minecraft:wheat]\n",
                ),
            ).also { this.rig = it }
        val report = rig.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        val body = rig.spawn("cow", 0.5, 0.5)
        val player = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 1.0, 5.0, 1.0))
        player.inventory.setItemInMainHand(ItemStack(item))

        // The first decision takes the wider snapshot, the next one sees the hands.
        rig.run(60)
        return checkNotNull(rig.behaviors.brain(body)).chooseScores()
    }

    @Test
    fun `a player who holds an item of the tag calls the animal`() {
        val scores = scores("holding(#grain)", Material.WHEAT)

        assertTrue("activity/follow" in scores, scores.toString())
    }

    @Test
    fun `a player with another item does not`() {
        val scores = scores("holding(#grain)", Material.STONE)

        assertFalse("activity/follow" in scores, scores.toString())
    }

    @Test
    fun `an item is asked by its id with the namespace`() {
        assertTrue("activity/follow" in scores("holding(minecraft:wheat)", Material.WHEAT))
    }

    @Test
    fun `an item is asked by its id without the namespace`() {
        assertTrue("activity/follow" in scores("holding(wheat)", Material.WHEAT))
    }

    @Test
    fun `a tag that is not in the content calls nobody`() {
        assertFalse("activity/follow" in scores("holding(#no_such_tag)", Material.WHEAT))
    }
}
