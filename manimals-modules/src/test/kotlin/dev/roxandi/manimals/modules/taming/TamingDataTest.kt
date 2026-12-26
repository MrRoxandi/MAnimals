package dev.roxandi.manimals.modules.taming

import dev.roxandi.manimals.modules.taming.domain.TamingState
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

class TamingDataTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private val server = MockBukkit.mock()

    private fun container() = HorseMock(server, UUID.randomUUID()).persistentDataContainer

    @Test
    fun `the bond of an animal is saved and read again`() {
        val box = container()
        val state =
            TamingState(
                owner = UUID(1, 2),
                trust = 42.5,
                lastCheck = 5,
                absentSince = 6,
                lastTreat = 7,
                fleeDay = 9,
                lastHit = 10,
                imprintDone = true,
            )
        TamingData.encode(state, box)
        assertEquals(state, TamingData.decode(1, box))
        assertEquals(TamingState(), TamingData.decode(1, container()))
    }

    @Test
    fun `version one drops anonymous holds while keeping the bond`() {
        val box = container()
        val state = TamingState(owner = UUID(1, 2), trust = 12.0, imprintDone = true)
        TamingData.encode(state, box)
        box.set(NamespacedKey("manimals", "break_count"), PersistentDataType.INTEGER, 2)
        box.set(NamespacedKey("manimals", "break_at"), PersistentDataType.LONG, 8)
        assertEquals(state, TamingData.decode(1, box))
    }

    @Test
    fun `a broken owner is refused`() {
        val box = container()
        TamingData.encode(TamingState(owner = UUID(1, 2)), box)
        box.set(
            org.bukkit.NamespacedKey("manimals", "owner"),
            org.bukkit.persistence.PersistentDataType.STRING,
            "nobody",
        )
        assertThrows(IllegalArgumentException::class.java) { TamingData.decode(1, box) }
    }
}
