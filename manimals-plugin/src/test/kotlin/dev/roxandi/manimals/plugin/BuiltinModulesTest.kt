package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-BRG-01")
class BuiltinModulesTest {
    private val craftEngine = NamespacedId.of("bridge/craftengine")

    @Test
    fun `no bridge is added without its plugin`() {
        assertTrue(builtinModules({ false }, { true }).isEmpty())
    }

    @Test
    fun `the CraftEngine bridge is added only when its plugin is installed and the bridge is on`() {
        assertEquals(listOf(craftEngine), builtinModules({ it == "CraftEngine" }, { true }).map { it.id })
        assertTrue(builtinModules({ it == "CraftEngine" }, { false }).isEmpty())
    }

    @Test
    fun `a placeholder bridge is added for each installed placeholder plugin`() {
        val ids = builtinModules({ it != "CraftEngine" }, { true }).map { it.id }
        assertEquals(2, ids.size)
        assertTrue(craftEngine !in ids)
    }
}
