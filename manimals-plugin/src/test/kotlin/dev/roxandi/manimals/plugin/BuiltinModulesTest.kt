package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-BRG-01")
class BuiltinModulesTest {
    @Test
    fun `the CraftEngine bridge is added only when its plugin is installed and the bridge is on`() {
        assertTrue(builtinModules({ false }, { true }).isEmpty())
        assertTrue(builtinModules({ true }, { false }).isEmpty())
        assertEquals(
            listOf(NamespacedId.of("bridge/craftengine")),
            builtinModules({ true }, { true }).map { it.id },
        )
    }
}
