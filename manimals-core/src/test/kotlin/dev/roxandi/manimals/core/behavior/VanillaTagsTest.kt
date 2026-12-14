package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** `behavior.vanilla_tags` (Q-111): a vanilla predator is `#predator` for `sense`, `near` and `@nearest`. */
class VanillaTagsTest {
    private fun read(config: String?): Pair<BehaviorSettings, List<Diagnostic>> {
        val diagnostics = mutableListOf<Diagnostic>()
        val root = config?.let { YamlLoader.load("config.yml", it).root as? MapNode }
        return behaviorSettings(root, diagnostics) to diagnostics
    }

    @Test
    fun `wolf and fox are predators without a config`() {
        val (settings, diagnostics) = read(null)
        assertEquals(mapOf("wolf" to setOf("predator"), "fox" to setOf("predator")), settings.vanillaTags)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `the section of config yml replaces the list of tags`() {
        val (settings, diagnostics) =
            read("behavior: { vanilla_tags: { pig: ['#prey'], wolf: ['#predator', '#hostile'] } }")
        assertEquals(mapOf("pig" to setOf("prey"), "wolf" to setOf("predator", "hostile")), settings.vanillaTags)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `a list of tags that is not a map is an error and keeps the defaults`() {
        val (settings, diagnostics) = read("behavior: { vanilla_tags: [wolf] }")
        assertEquals(BehaviorSettings().vanillaTags, settings.vanillaTags)
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
    }

    @Test
    fun `a vanilla entity is a predator next to an animal, a species has its own tags`() {
        val wolf = Neighbor("wolf", null, false, 2.0, setOf("predator"))
        val cow = Neighbor("cow", null, false, 2.0)
        assertTrue(wolf.matches("#predator"))
        assertTrue(wolf.tagged("predator"))
        assertFalse(cow.matches("#predator"))
        assertTrue(wolf.matches("wolf"))
    }
}
