package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Rate
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.testkit.VirtualClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private val AT = SourcePos("vars.yml", 1, 1)

private fun declaration(
    name: String,
    type: VarType,
    initial: Any? = null,
    decay: Rate? = null,
    ttl: Ticks? = null,
) = VarDecl(name, type, initial, decay, ttl, AT)

class BehaviorVariablesTest {
    private val clock = VirtualClock()
    private val warnings = mutableListOf<String>()

    private fun variables(
        vararg declarations: VarDecl,
        snapshot: Map<String, VarSnapshot>? = null,
    ) = BehaviorVariables(declarations.associateBy { it.name }, clock, { warnings += it }, snapshot)

    @Test
    fun `an entry starts from its initial value and a lifetime`() {
        val variables =
            variables(
                declaration("a", VarType.INT, initial = 2, ttl = Ticks(100)),
                declaration("b", VarType.DOUBLE, initial = 1.0, decay = Rate(1.0, Ticks(1))),
                declaration("c", VarType.INT),
            )
        assertEquals(2, variables.get("a"))
        assertEquals(1.0, variables.get("b"))
        assertNull(variables.get("c"))
        assertEquals(100L, variables.snapshot()["a"]?.ttlIn)
        clock.advanceTicks(50)
        variables.advance()
        assertEquals(0.0, variables.get("b"))
        assertEquals(50L, variables.snapshot()["a"]?.ttlIn)
        variables.set("c", 5L)
        variables.advance()
        assertEquals(5L, variables.get("c"))
    }

    @Test
    fun `a snapshot keeps a fitting value and drops a wrong one`() {
        val variables =
            variables(
                declaration("n", VarType.INT, initial = 1),
                snapshot = mapOf("n" to VarSnapshot("text"), "gone" to VarSnapshot(4)),
            )
        assertEquals(1, variables.get("n"))
        assertNull(variables.get("gone"))
        assertEquals(1, variables.snapshot()["n"]?.value)
        assertNull(variables.snapshot()["n"]?.ttlIn)
    }

    @Test
    fun `a set type that does not fit is refused and an unknown name warns`() {
        val variables = variables(declaration("n", VarType.INT))
        variables.set("n", "text")
        assertTrue("is int" in warnings.single())
        warnings.clear()
        variables.set("missing", 1)
        assertEquals("there is no variable \"missing\"", warnings.single())
        assertNull(variables.get("missing"))
    }

    @Test
    fun `decay moves a number to zero and ttl brings the initial back`() {
        val variables =
            variables(
                declaration("n", VarType.DOUBLE, initial = 10.0, decay = Rate(1.0, Ticks(2)), ttl = Ticks(40)),
                declaration("i", VarType.INT, initial = 10, decay = Rate(1.0, Ticks(3))),
                declaration("idle", VarType.INT, decay = Rate(1.0, Ticks(1))),
            )
        clock.advanceTicks(20)
        variables.advance()
        assertEquals(0.0, variables.get("n"))
        assertEquals(4L, variables.get("i"))
        assertNull(variables.get("idle"))
        clock.advanceTicks(20)
        variables.advance()
        assertEquals(10.0, variables.get("n"))
        variables.advance()
        assertEquals(10.0, variables.get("n"))
    }

    @Test
    fun `a change reads a text as the type of the variable`() {
        val variables =
            variables(
                declaration("i", VarType.INT),
                declaration("d", VarType.DOUBLE),
                declaration("b", VarType.BOOL),
                declaration("s", VarType.STRING),
                declaration("t", VarType.DURATION),
                declaration("l", VarType.LOCATION),
            )
        variables.change("i", "7", 2)
        assertEquals(9L, variables.get("i"))
        variables.change("d", "0.5", 0.25)
        assertEquals(0.75, variables.get("d"))
        variables.change("b", "true", null)
        assertEquals(true, variables.get("b"))
        variables.change("s", "any", null)
        assertEquals("any", variables.get("s"))
        variables.change("t", "2s", null)
        assertEquals(Ticks(40), variables.get("t"))
        variables.change("l", "1 2 3", null)
        assertEquals("1 2 3", variables.get("l"))
        assertEquals(emptyList<String>(), warnings)
    }

    @Test
    fun `a change of a wrong text or a plain add warns`() {
        val variables = variables(declaration("i", VarType.INT), declaration("s", VarType.STRING))
        variables.change("i", "x", null)
        assertTrue("not a value" in warnings.last())
        warnings.clear()
        variables.change("s", null, 1)
        assertTrue("add works on int and double" in warnings.single())
        warnings.clear()
        variables.change("missing", "1", null)
        assertEquals(listOf("there is no variable \"missing\""), warnings)
        warnings.clear()
        assertNull(variables.get("missing"))
        variables.change("i", "1", "text")
        assertEquals(1L, variables.get("i"))
    }

    @Test
    fun `a rebind keeps a value of the same type and a different one starts fresh`() {
        val variables = variables(declaration("n", VarType.INT, ttl = Ticks(100)), declaration("old", VarType.INT))
        variables.set("n", 5L)
        variables.set("old", 3L)
        clock.advanceTicks(30)
        variables.rebind(
            mapOf(
                "n" to declaration("n", VarType.INT, ttl = Ticks(50)),
                "old" to declaration("old", VarType.STRING),
                "fresh" to declaration("fresh", VarType.INT),
            ),
        )
        assertEquals(5L, variables.get("n"))
        assertNull(variables.get("old"))
        assertNull(variables.get("fresh"))
        assertEquals(70L, variables.snapshot()["n"]?.ttlIn)
        val noTtl = variables.snapshot()["fresh"]
        assertNull(noTtl?.ttlIn)
    }

    @Test
    fun `a rebound variable without a ttl loses the old expiry`() {
        val variables = variables(declaration("n", VarType.INT, ttl = Ticks(10)))
        variables.set("n", 1L)
        variables.rebind(mapOf("n" to declaration("n", VarType.INT)))
        assertNull(variables.snapshot()["n"]?.ttlIn)
        assertEquals(1L, variables.get("n"))
    }
}
