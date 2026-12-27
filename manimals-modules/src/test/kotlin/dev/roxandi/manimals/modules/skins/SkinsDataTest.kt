package dev.roxandi.manimals.modules.skins

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

class SkinsDataTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private val server = MockBukkit.mock()

    private fun container() = HorseMock(server, UUID.randomUUID()).persistentDataContainer

    @Test
    fun `the skins of an animal are saved and read again`() {
        val box = container()
        val state = SkinState(setOf("ghost", "black"), true)
        SkinsData.encode(state, box)
        assertEquals(state, SkinsData.decode(1, box))
        assertEquals(state, SkinsData.decode(2, box))
        val timed = state.copy(temporary = mapOf("white" to 420L))
        SkinsData.encode(timed, box)
        assertEquals(timed, SkinsData.decode(2, box))
        assertEquals(SkinState(), SkinsData.decode(1, container()))
    }
}
