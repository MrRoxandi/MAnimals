package dev.roxandi.manimals.modules.personality

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PersonalityAxis
import dev.roxandi.manimals.modules.shared.FakeRegistries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class PersonalityModuleTest {
    @Test
    @Tag("R-PERS-01")
    fun `the module registers the five axes of character`() {
        val registries = FakeRegistries()
        val module = PersonalityModule()
        assertEquals(NamespacedId.of("personality"), module.id)
        module.onLoad(registries)
        assertEquals(
            listOf("bravery", "aggression", "sociability", "curiosity", "docility"),
            registries.personalityAxes.all().map { it.id.path },
        )
    }

    @Test
    @Tag("R-PERS-01")
    fun `an axis of an addon sits beside the standard ones`() {
        val registries = FakeRegistries()
        registries.personalityAxes.register(
            object : PersonalityAxis {
                override val id = NamespacedId.of("truffles", "greed")
            },
        )
        PersonalityModule().onLoad(registries)
        assertEquals(6, registries.personalityAxes.all().size)
    }
}
