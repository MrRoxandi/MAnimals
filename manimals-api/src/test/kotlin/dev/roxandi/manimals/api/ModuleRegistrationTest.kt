package dev.roxandi.manimals.api

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ModuleRegistrationTest {
    @Test
    fun `the Java factory validates IDs and registers the state under its capability`() {
        lateinit var module: AnimalModule
        val registration =
            object : ModuleRegistration {
                override fun hasBuiltin(id: String) = false

                override fun register(value: AnimalModule) {
                    module = value
                }
            }
        val state = object : BehaviorState {}

        fun register(
            id: String,
            dependency: String,
        ) = registration.registerState(id, setOf(dependency), mapOf("type" to setOf("oak"))) { state }
        assertThrows<IllegalArgumentException> { register("hunt", "manimals:needs") }
        assertThrows<IllegalArgumentException> { register("test:hunt", "needs") }
        register("test:hunt", "manimals:needs")
        assertEquals("test:hunt", module.id.value)
        assertEquals(setOf(NamespacedId.of("needs")), module.requires)
        val registries = mockk<Registries>()
        val states = mockk<Registry<BehaviorStateType>>(relaxed = true)
        every { registries.behaviorStates } returns states
        module.onLoad(registries)
        val type = module as BehaviorStateType
        verify { states.register(type) }
        assertSame(state, type.create(emptyMap()))
        assertEquals(setOf("oak"), type.parameterChoices["type"])
    }
}
