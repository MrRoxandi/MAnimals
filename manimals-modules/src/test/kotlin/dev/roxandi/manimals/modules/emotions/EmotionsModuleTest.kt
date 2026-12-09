package dev.roxandi.manimals.modules.emotions

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.modules.shared.FakeRegistries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class EmotionsModuleTest {
    @Test
    @Tag("R-EMO-01")
    fun `the module registers the standard emotions`() {
        val registries = FakeRegistries()
        val module = EmotionsModule()
        assertEquals(NamespacedId.of("emotions"), module.id)
        module.onLoad(registries)
        assertEquals(EmotionsModule.EMOTIONS, registries.emotions.all().map { it.id.path })
    }
}
