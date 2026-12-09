package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.DeathCauses
import dev.roxandi.manimals.api.DropSpec
import dev.roxandi.manimals.api.DropTable
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.core.items.CoreItemProviders
import dev.roxandi.manimals.engine.random.RandomSource
import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val BEEF = ItemRef("minecraft", "beef")
private val LEATHER = ItemRef("minecraft", "leather")

/** Rolls of [values] for the shares and rolls of [ints], so that one line of the table is one test. */
private class Rolled(
    private val values: MutableList<Double> = mutableListOf(),
    private val ints: MutableList<Int> = mutableListOf(),
) : RandomSource {
    override fun nextDouble(): Double = values.removeFirst()

    override fun nextInt(bound: Int): Int = ints.removeFirst().also { check(it in 0 until bound) }

    override fun stream(event: Long): RandomSource = this
}

private fun drop(
    item: ItemRef = BEEF,
    amount: IntRange = 1..1,
    chance: Double = 1.0,
    causes: Set<String> = emptySet(),
) = DropSpec(item, amount, chance, causes)

class DropsTest {
    private val items = CoreItemProviders()

    @Test
    @Tag("R-HLTH-05")
    fun `a thinner animal drops an entry less often`() {
        val entry = drop(chance = 0.5)
        val table = DropTable(listOf(entry))

        assertEquals(1, dropOf(table, 1.0, DeathCauses.PLAYER, Rolled(mutableListOf(0.49)), items).size)
        assertEquals(0, dropOf(table, 0.5, DeathCauses.PLAYER, Rolled(mutableListOf(0.49)), items).size)
        assertEquals(1, dropOf(table, 0.5, DeathCauses.PLAYER, Rolled(mutableListOf(0.24)), items).size)
    }

    @Test
    @Tag("R-HLTH-05")
    fun `only the entries of the cause drop`() {
        val table =
            DropTable(
                listOf(
                    drop(BEEF, causes = setOf(DeathCauses.PLAYER, DeathCauses.PREDATOR)),
                    drop(LEATHER),
                ),
            )

        val byPlayer = dropOf(table, 1.0, DeathCauses.PLAYER, Rolled(), items)
        assertEquals(listOf(Material.BEEF, Material.LEATHER), byPlayer.map { it.type })
        val byFire = dropOf(table, 1.0, DeathCauses.ENVIRONMENT, Rolled(), items)
        assertEquals(listOf(Material.LEATHER), byFire.map { it.type })
    }

    @Test
    @Tag("R-HLTH-05")
    fun `a diseased carcass gives its share of the amount`() {
        val table = DropTable(listOf(drop(amount = 2..2)), diseasedMult = 0.5)

        val healthy = dropOf(table, 1.0, DeathCauses.PLAYER, Rolled(), items)
        assertEquals(2, healthy.single().amount)
        val diseased = dropOf(table, 1.0, DeathCauses.disease("flu"), Rolled(), items)
        assertEquals(1, diseased.single().amount)
    }

    @Test
    fun `an amount is rolled inside its range`() {
        val table = DropTable(listOf(drop(amount = 1..3)))

        val rolled = dropOf(table, 1.0, DeathCauses.OTHER, Rolled(ints = mutableListOf(2)), items)
        assertEquals(3, rolled.single().amount)
    }

    @Test
    fun `no entry and a weight of zero drop nothing`() {
        assertEquals(emptyList<Any>(), dropOf(DropTable(), 1.0, DeathCauses.OTHER, Rolled(), items))
        val table = DropTable(listOf(drop(chance = 1.0)))
        assertEquals(0, dropOf(table, 0.0, DeathCauses.OTHER, Rolled(), items).size)
    }
}
