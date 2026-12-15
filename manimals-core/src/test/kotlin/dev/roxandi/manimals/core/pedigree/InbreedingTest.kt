package dev.roxandi.manimals.core.pedigree

import dev.roxandi.manimals.api.Parents
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

@Tag("R-GEN-03")
class InbreedingTest {
    private fun id(n: Int) = UUID(0, n.toLong())

    private fun mapOfParents(vararg pairs: Pair<UUID, Parents>): Map<UUID, Parents> = pairs.toMap()

    @Test
    fun `unrelated or unknown parents give zero`() {
        val s = id(1)
        val d = id(2)
        val x = id(3)
        assertEquals(
            0.0,
            Inbreeding.coefficient(s, x, mapOfParents(s to Parents(null, null), x to Parents(null, null))),
        )
        assertEquals(0.0, Inbreeding.coefficient(null, d, emptyMap()))
        assertEquals(0.0, Inbreeding.coefficient(s, null, emptyMap()))
        assertEquals(0.0, Inbreeding.coefficient(s, d, emptyMap()))
    }

    @Test
    fun `full siblings give a quarter`() {
        val p1 = id(10)
        val p2 = id(11)
        val s = id(1)
        val d = id(2)
        val pedigree = mapOfParents(s to Parents(p1, p2), d to Parents(p1, p2))
        assertEquals(0.25, Inbreeding.coefficient(s, d, pedigree), 1e-12)
    }

    @Test
    fun `half siblings give an eighth`() {
        val shared = id(1)
        val d1 = id(2)
        val d2 = id(3)
        val a = id(30)
        val b = id(31)
        val pedigree = mapOfParents(a to Parents(shared, d1), b to Parents(shared, d2))
        assertEquals(0.125, Inbreeding.coefficient(a, b, pedigree), 1e-12)
    }

    @Test
    fun `a parent and its child give a quarter`() {
        val p = id(1)
        val q = id(2)
        val child = id(30)
        val pedigree = mapOfParents(child to Parents(p, q))
        assertEquals(0.25, Inbreeding.coefficient(p, child, pedigree), 1e-12)
        assertEquals(0.25, Inbreeding.coefficient(child, p, pedigree), 1e-12)
    }

    @Test
    fun `a grandparent and its grandchild give an eighth`() {
        val p = id(1)
        val q = id(2)
        val child = id(30)
        val grand = id(31)
        val pedigree = mapOfParents(child to Parents(p, q), grand to Parents(child, null))
        assertEquals(0.125, Inbreeding.coefficient(p, grand, pedigree), 1e-12)
        assertEquals(0.125, Inbreeding.coefficient(grand, p, pedigree), 1e-12)
    }

    @Test
    fun `the inbreeding of a parent raises the kinship of its children`() {
        // G is the child of full sibs, so F(G) = 0.25; K and K2 are full sibs with parents G and an unrelated H.
        val p1 = id(10)
        val p2 = id(11)
        val s = id(1)
        val d = id(2)
        val g = id(40)
        val h = id(41)
        val k = id(42)
        val k2 = id(43)
        val pedigree =
            mapOfParents(
                s to Parents(p1, p2),
                d to Parents(p1, p2),
                g to Parents(s, d),
                k to Parents(g, h),
                k2 to Parents(g, h),
            )
        assertEquals(0.25, Inbreeding.coefficient(s, d, pedigree), 1e-12)
        // Kinship of K and K2 = 0.5 * (kinship of G with K2 + kinship of H with K2); G with K2 = 0.625 / 2.
        assertEquals(0.28125, Inbreeding.coefficient(k, k2, pedigree), 1e-12)
    }

    @Test
    fun `a parent left out of the loaded tree counts as unknown`() {
        val p1 = id(10)
        val p2 = id(11)
        val s = id(1)
        val d = id(2)
        // The depth cut leaves S and D in the map with their parents unknown.
        val shallow = mapOfParents(s to Parents(null, null), d to Parents(null, null))
        assertEquals(0.0, Inbreeding.coefficient(s, d, shallow))
        assertEquals(0.25, Inbreeding.coefficient(s, d, mapOfParents(s to Parents(p1, p2), d to Parents(p1, p2))))
    }

    @Test
    fun `a cycle in stored data is treated as unrelated and does not hang`() {
        val a = id(50)
        val b = id(51)
        val loop = mapOfParents(a to Parents(b, null), b to Parents(a, null))
        val coefficient = Inbreeding.coefficient(a, b, loop)
        assertTrue(coefficient.isFinite() && coefficient in 0.0..1.0, coefficient.toString())
    }
}
