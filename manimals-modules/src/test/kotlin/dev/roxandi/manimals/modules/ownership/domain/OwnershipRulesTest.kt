package dev.roxandi.manimals.modules.ownership.domain

import dev.roxandi.manimals.api.AccessRights
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

class OwnershipRulesTest {
    private val owner = UUID(0, 1)
    private val friend = UUID(0, 2)
    private val cousin = UUID(0, 3)

    @Test
    @Tag("R-OWN-01")
    fun `the owner may do everything and a friend only what was granted`() {
        val state = OwnershipState().grant(friend, setOf(AccessRights.FEED, AccessRights.RIDE))
        for (right in AccessRights.ALL) assertTrue(allowed(owner, state, owner, right, emptySet()))
        assertTrue(allowed(owner, state, friend, AccessRights.RIDE, emptySet()))
        assertFalse(allowed(owner, state, friend, AccessRights.SLAUGHTER, emptySet()))
        assertFalse(allowed(owner, state, cousin, AccessRights.FEED, emptySet()))
        assertTrue(allowed(null, state, cousin, AccessRights.MANAGE, emptySet()))
    }

    @Test
    @Tag("R-OWN-01")
    fun `a member of a family group may feed, milk and ride but not slaughter or manage`() {
        val state = OwnershipState()
        val family = setOf(cousin)
        for (right in FAMILY_RIGHTS) assertTrue(allowed(owner, state, cousin, right, family))
        assertFalse(allowed(owner, state, cousin, AccessRights.SLAUGHTER, family))
        assertFalse(allowed(owner, state, cousin, AccessRights.MANAGE, family))
        assertFalse(allowed(owner, state, friend, AccessRights.FEED, family))
    }

    @Test
    @Tag("R-OWN-01")
    fun `rights are granted additively and taken away together`() {
        val first = OwnershipState().grant(friend, setOf(AccessRights.FEED))
        val second = first.grant(friend, setOf(AccessRights.MILK))
        assertEquals(setOf(AccessRights.FEED, AccessRights.MILK), second.access[friend])
        assertEquals(emptyMap<UUID, Set<String>>(), second.revoke(friend).access)
        assertEquals(first.access, first.revoke(cousin).access)
    }

    @Test
    fun `only known rights survive and keep their order`() {
        assertEquals(
            listOf(AccessRights.FEED, AccessRights.MANAGE),
            knownRights(listOf("MANAGE", "fly", "feed")).toList(),
        )
        assertEquals(emptySet<String>(), knownRights(listOf("fly")))
    }

    @Test
    @Tag("R-OWN-02")
    fun `the limit is the largest limit permission or the default`() {
        assertEquals(10, limitOf(listOf("manimals.animals"), 10))
        assertEquals(
            20,
            limitOf(listOf("manimals.limit.5", "manimals.limit.20", "manimals.limit.x", "manimals.limit.-3"), 10),
        )
        assertEquals(0, limitOf(listOf("manimals.limit.0"), 10))
        assertTrue(overLimit(3, 3))
        assertFalse(overLimit(2, 3))
    }

    @Test
    @Tag("R-SIM-09")
    fun `a chunk is full at its limit and zero means no limit`() {
        assertTrue(chunkFull(4, 4))
        assertFalse(chunkFull(3, 4))
        assertFalse(chunkFull(100, 0))
        assertFalse(chunkFull(100, -1))
    }

    @Test
    @Tag("R-OWN-05")
    fun `the index is written again after the interval`() {
        assertTrue(flushDue(null, 0, 100))
        assertFalse(flushDue(0, 99, 100))
        assertTrue(flushDue(0, 100, 100))
    }

    @Test
    fun `a name is trimmed and cut and empty names are dropped`() {
        assertEquals("Bella", cleanName("  Bella ", 32))
        assertEquals("Be", cleanName("Bella", 2))
        assertNull(cleanName("   ", 32))
        assertNull(cleanName(null, 32))
    }
}
