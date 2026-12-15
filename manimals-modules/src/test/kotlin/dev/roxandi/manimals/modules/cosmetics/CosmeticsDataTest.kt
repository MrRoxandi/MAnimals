package dev.roxandi.manimals.modules.cosmetics

import dev.roxandi.manimals.modules.cosmetics.CosmeticsData
import dev.roxandi.manimals.modules.cosmetics.Worn
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

class CosmeticsDataTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private val server = MockBukkit.mock()

    private fun container() = HorseMock(server, UUID.randomUUID()).persistentDataContainer

    @Test
    fun `what an animal wears is saved and read again, and an empty slot is dropped`() {
        val box = container()
        val worn =
            Worn(
                mapOf(
                    "saddle" to listOf("minecraft:saddle"),
                    "bows" to listOf("a:b;ff00ff", "a:c"),
                    "head" to emptyList(),
                ),
            )
        CosmeticsData.encode(worn, box)
        assertEquals(Worn(worn.slots - "head"), CosmeticsData.decode(1, box))
        assertEquals(Worn(), CosmeticsData.decode(1, container()))
    }
}
