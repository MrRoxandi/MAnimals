package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.modules.ownership.OwnershipData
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
    fun `the ownership of an animal is saved and read again`() {
        val box = container()
        val state = OwnershipState(mapOf(UUID(1, 2) to setOf("feed", "ride"), UUID(3, 4) to emptySet()), "Bella")
        OwnershipData.encode(state, box)
        assertEquals(state, OwnershipData.decode(1, box))
        assertEquals(OwnershipState(), OwnershipData.decode(1, container()))
    }
}
