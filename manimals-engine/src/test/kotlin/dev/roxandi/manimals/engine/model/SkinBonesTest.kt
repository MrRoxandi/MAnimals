package dev.roxandi.manimals.engine.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class SkinBonesTest {
    @Test
    @Tag("R-SKIN-03")
    fun `a skin lacking a tag bone of the base model is told by name, a size suffix does not matter`() {
        val base = setOf("part#saddle", "cos#head@large", "seat#rider", "body", "tail")
        assertEquals(setOf("seat#rider"), missingTags(base, setOf("part#saddle", "cos#head", "body")))
        assertEquals(emptySet<String>(), missingTags(base, base + "extra"))
        assertEquals(emptySet<String>(), missingTags(setOf("body"), emptySet()))
    }
}
