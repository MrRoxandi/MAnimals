package dev.roxandi.manimals.core.content

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-BRG-01")
class BridgeSwitchTest {
    @Test
    fun `a bridge is on unless config yml says false`() {
        assertTrue(bridgeEnabled(null, "craftengine"))
        assertTrue(bridgeEnabled("bridges:\n  craftengine: true\n", "craftengine"))
        assertTrue(bridgeEnabled("bridges:\n  another: false\n", "craftengine"))
        assertTrue(bridgeEnabled("bridges: not a map\n", "craftengine"))
        assertFalse(bridgeEnabled("bridges:\n  craftengine: false\n", "craftengine"))
    }
}
