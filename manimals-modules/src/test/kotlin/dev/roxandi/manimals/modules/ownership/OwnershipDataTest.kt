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
