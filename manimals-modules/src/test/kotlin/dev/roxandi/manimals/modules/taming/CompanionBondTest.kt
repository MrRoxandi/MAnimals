package dev.roxandi.manimals.modules.taming

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class CompanionBondTest {
    @Test
    fun `assignment checks the previous owner even when the section is dormant`() {
        val owner = UUID(1, 1)
        val other = UUID(2, 2)
        val bought = checkNotNull(TamingData.assign(null, null, owner, 22.0, 5))
        assertEquals(owner, bought.owner)
        assertEquals(22.0, bought.trust)
        assertNull(TamingData.assign(null, owner, other, 13.0, 6))
        assertNull(TamingData.assign(bought, null, other, 13.0, 6))
        assertNull(TamingData.assign(bought, other, owner, 13.0, 6))
        val transferred = checkNotNull(TamingData.assign(bought, owner, other, 13.0, 6))
        assertEquals(other, transferred.owner)
        assertEquals(22.0, transferred.trust)
        assertEquals(6L, transferred.lastCheck)
    }
}
