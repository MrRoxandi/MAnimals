package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-BRG-01")
class BuiltinModulesTest {
    private val craftEngine = NamespacedId.of("bridge/craftengine")

    @Test
    fun `no bridge is added without its plugin`() {
        assertTrue(builtinModules({ false }, { true }).isEmpty())
    }

    @Test
    fun `the CraftEngine bridge is added only when its plugin is installed and the bridge is on`() {
        assertEquals(listOf(craftEngine), builtinModules({ it == "CraftEngine" }, { true }).map { it.id })
        assertTrue(builtinModules({ it == "CraftEngine" }, { false }).isEmpty())
    }

    @Test
    fun `all installed bridges can be switched off independently`() {
        assertTrue(builtinModules({ true }, { false }).isEmpty())
        for (id in listOf("placeholderapi", "miniplaceholders")) {
            assertEquals(NamespacedId.of("bridge/$id"), builtinModules({ true }, { it == id }).single().id)
        }
    }

    @Test
    fun `a placeholder bridge is added for each installed placeholder plugin`() {
        val ids =
            builtinModules({ it == "PlaceholderAPI" || it == "MiniPlaceholders" }, { true })
                .map { it.id }
        assertEquals(2, ids.size)
        assertTrue(craftEngine !in ids)
    }

    @Test
    fun `the RoseLoot bridge is added only when its plugin is installed and the bridge is on`() {
        val roseLoot = NamespacedId.of("bridge/roseloot")
        assertEquals(listOf(roseLoot), builtinModules({ it == "RoseLoot" }, { true }).map { it.id })
        assertTrue(builtinModules({ it == "RoseLoot" }, { false }).isEmpty())
    }

    @Test
    @Tag("R-BRG-02")
    fun `the RealisticSeasons bridge is added only when its plugin is installed and the bridge is on`() {
        val seasons = NamespacedId.of("bridge/realisticseasons")
        assertEquals(listOf(seasons), builtinModules({ it == "RealisticSeasons" }, { true }).map { it.id })
        assertTrue(builtinModules({ it == "RealisticSeasons" }, { false }).isEmpty())
    }

    @Test
    @Tag("R-BRG-04")
    fun `the WorldGuard bridge is added only when its plugin is installed and the bridge is on`() {
        val guard = NamespacedId.of("bridge/worldguard")
        assertEquals(listOf(guard), builtinModules({ it == "WorldGuard" }, { true }).map { it.id })
        assertTrue(builtinModules({ it == "WorldGuard" }, { false }).isEmpty())
        assertTrue(builtinModules({ false }, { true }).isEmpty())
    }

    @Test
    fun `the CustomCrops bridge is added only when its plugin is installed and the bridge is on`() {
        val customCrops = NamespacedId.of("bridge/customcrops")
        assertEquals(listOf(customCrops), builtinModules({ it == "CustomCrops" }, { true }).map { it.id })
        assertTrue(builtinModules({ it == "CustomCrops" }, { false }).isEmpty())
    }
}
