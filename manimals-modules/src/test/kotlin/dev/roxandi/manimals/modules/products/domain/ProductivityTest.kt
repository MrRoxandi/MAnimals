package dev.roxandi.manimals.modules.products.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ProductivityTest {
    @Test
    @Tag("R-LIFE-04")
    fun `an old animal gives its products less often`() {
        assertEquals(1_200L, Productivity.period(every = 600, share = 0.5))
        assertEquals(600L, Productivity.period(every = 600, share = 1.0))
        // A shorter period is never zero, whatever the share.
        assertEquals(1L, Productivity.period(every = 1, share = 100.0))
    }

    @Test
    @Tag("R-LIFE-04")
    fun `a share of zero turns a timed product off`() {
        assertNull(Productivity.period(every = 600, share = 0.0))
        assertNull(Productivity.period(every = 600, share = -1.0))
    }
}
