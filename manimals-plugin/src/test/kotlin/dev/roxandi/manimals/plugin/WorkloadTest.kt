package dev.roxandi.manimals.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WorkloadTest {
    @Test
    fun `quantiles use nearest ranks including small windows and outliers`() {
        val samples = LongArray(100) { 100L - it }
        assertEquals("50/95/99", quantiles(samples))
        assertEquals("1/200/200", quantiles(longArrayOf(200, 1)))
    }
}
