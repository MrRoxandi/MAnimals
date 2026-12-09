package dev.roxandi.manimals.modules.needs.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ThresholdsTest {
    private val low = NeedThresholds(low = 30.0, critical = 10.0)

    @Test
    @Tag("R-NEED-08")
    fun `a need seen above the thresholds is armed for a crossing`() {
        val status = Thresholds.initial(80.0, low)
        assertEquals(NeedStatus(true, true), status)
        val crossing = Thresholds.cross(status, 29.0, low)
        assertEquals(true, crossing.sentLow)
        assertEquals(false, crossing.sentCritical)
    }

    @Test
    @Tag("R-NEED-08")
    fun `a need seen below the thresholds does not report a crossing it did not have`() {
        val status = Thresholds.initial(20.0, low)
        assertEquals(false, Thresholds.cross(status, 19.0, low).sentLow)
    }

    @Test
    @Tag("R-NEED-08")
    fun `a reported need waits for the threshold plus the hysteresis`() {
        var status = Thresholds.cross(NeedStatus(), 25.0, low).status
        // Hovering just under the threshold does not report again.
        status = Thresholds.cross(status, 29.9, low).status
        assertEquals(false, Thresholds.cross(status, 25.0, low).sentLow)
        status = Thresholds.cross(status, 34.9, low).status
        assertEquals(false, Thresholds.cross(status, 25.0, low).sentLow)
        // Above threshold + hysteresis (35) it is armed again.
        status = Thresholds.cross(status, 35.0, low).status
        assertEquals(true, Thresholds.cross(status, 25.0, low).sentLow)
    }

    @Test
    @Tag("R-NEED-08")
    fun `both thresholds can cross in one step`() {
        val crossing = Thresholds.cross(NeedStatus(), 5.0, low)
        assertEquals(true, crossing.sentLow)
        assertEquals(true, crossing.sentCritical)
        assertEquals(NeedStatus(false, false), crossing.status)
    }

    @Test
    @Tag("R-NEED-08")
    fun `a custom hysteresis widens the re-arm band`() {
        val status = Thresholds.cross(NeedStatus(), 25.0, low, hysteresis = 10.0).status
        assertEquals(false, Thresholds.cross(status, 25.0, low, hysteresis = 10.0).sentLow)
        val rearmed = Thresholds.cross(status, 40.0, low, hysteresis = 10.0).status
        assertEquals(true, Thresholds.cross(rearmed, 25.0, low, hysteresis = 10.0).sentLow)
    }

    @Test
    @Tag("R-NEED-08")
    fun `a value that hovers below the threshold is reported once`() {
        var status = Thresholds.initial(40.0, low)
        val sent = mutableListOf<Double>()
        listOf(29.0, 28.0, 27.0, 36.0, 29.0, 28.0).forEach { value ->
            val crossing = Thresholds.cross(status, value, low)
            if (crossing.sentLow) sent += value
            status = crossing.status
        }
        assertEquals(listOf(29.0, 29.0), sent)
    }
}
