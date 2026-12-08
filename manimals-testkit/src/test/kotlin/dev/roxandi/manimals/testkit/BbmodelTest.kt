package dev.roxandi.manimals.testkit

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.Path

class BbmodelTest {
    private fun read(name: String): BbmodelContents {
        val resource = checkNotNull(javaClass.getResource("/models/$name.bbmodel")) { "no model $name" }
        return readBbmodel(resource.readText())
    }

    private fun BbmodelContents.tags() = bones.filter { '#' in it }.toSet()

    @Test
    fun `generated model — reads back with the same bones and animations`() {
        // A name that needs both escapes of JSON.
        val awkward = """say "hi" \o/"""
        val model =
            Bbmodel(
                "a",
                listOf(Bone("root", listOf(Bone(awkward, listOf(Bone("part#x/y"))))), Bone("tail")),
                listOf("idle", "walk"),
            )

        val contents = readBbmodel(model.toJson())

        assertEquals(listOf("root", awkward, "part#x/y", "tail"), contents.bones)
        assertEquals(listOf("idle", "walk"), contents.animations)
    }

    @Test
    fun `committed models — are what the generator produces`() {
        testModels.forEach {
            GoldenFile.assertMatches("${it.name}.bbmodel", it.toJson(), Path("src/main/resources/models"))
        }
    }

    @Test
    fun `quadruped — has the standard tags and animations`() {
        val model = read("test_quadruped")

        assertEquals(
            setOf("cos#head@large", "part#saddle/leather", "part#saddle/war", "seat#rider", "hide#mane", "hit#head"),
            model.tags(),
        )
        assertEquals(listOf("idle", "walk", "walk_scared", "lie_down"), model.animations)
        assertEquals(model.bones.size, model.bones.toSet().size)
    }

    @Test
    fun `bird — small bones, lays eggs and flies, cannot run`() {
        val model = read("test_bird")

        assertTrue(model.tags().isNotEmpty() && model.tags().all { it.endsWith("@small") })
        assertTrue(model.animations.containsAll(listOf("idle", "walk", "fly", "lay_egg")))
        assertTrue("run" !in model.animations)
    }

    @Test
    fun `mismatching skin — lacks some tags of the quadruped`() {
        val skin = read("test_skin_mismatch").tags()
        val quadruped = read("test_quadruped").tags()

        assertTrue(quadruped.containsAll(skin) && skin.size < quadruped.size)
    }

    @Test
    fun `cosmetic bow — has a bone per size`() {
        assertEquals(listOf("bow@small", "bow@medium", "bow@large"), read("test_cosmetic_bow").bones)
    }
}
