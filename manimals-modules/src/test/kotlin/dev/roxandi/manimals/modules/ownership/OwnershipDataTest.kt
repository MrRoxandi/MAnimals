package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.HomeAnchor
import dev.roxandi.manimals.modules.ownership.domain.OwnershipState
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

class OwnershipDataTest {
    @Test
    fun `promotion retains owner grants and transfer clears only access`() {
        val owner = UUID(1, 2)
        val next = UUID(2, 1)
        val state = OwnershipState(mapOf(next to setOf("feed")), "Milo")
        assertEquals(OwnershipState(), OwnershipData.assign(null, null, owner, 10.0, 0))
        assertEquals(state, OwnershipData.assign(state, owner, owner, 10.0, 0))
        assertEquals(OwnershipState(name = "Milo"), OwnershipData.assign(state, owner, next, 10.0, 0))
    }

    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private val server = MockBukkit.mock()

    private fun container() = HorseMock(server, UUID.randomUUID()).persistentDataContainer

    @Test
    fun `an owner change strips home even if the original owner buys it back`() {
        val owner = UUID(1, 2)
        val next = UUID(2, 1)
        val home = HomeAnchor(UUID(3, 4), owner, UUID(4, 3), -31, 90, 12, "yard")
        val state = OwnershipState(home = home)
        val box = container()
        OwnershipData.encode(state, box)
        assertEquals(state, OwnershipData.decode(1, box))
        assertEquals(state, OwnershipData.assign(state, owner, owner, 10.0, 0))
        val sold = OwnershipData.assign(state, owner, next, 10.0, 0)
        assertEquals(OwnershipState(), OwnershipData.assign(sold, next, owner, 10.0, 0))
    }

    @Test
    fun `the ownership of an animal is saved and read again`() {
        val box = container()
        val state = OwnershipState(mapOf(UUID(1, 2) to setOf("feed", "ride"), UUID(3, 4) to emptySet()), "Bella")
        OwnershipData.encode(state, box)
        assertEquals(state, OwnershipData.decode(1, box))
        assertEquals(OwnershipState(), OwnershipData.decode(1, container()))
    }
}
