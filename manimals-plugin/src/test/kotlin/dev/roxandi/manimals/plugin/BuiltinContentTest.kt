package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.CoreSnapshot
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.testkit.GoldenFile
import dev.roxandi.manimals.testkit.SimWorld
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

/** The content that ships in the jar: it loads without a diagnostic, and its species behave as the scenarios say. */
class BuiltinContentTest {
    private val species = listOf("chicken", "cow", "horse")

    private fun withContent(body: (CoreSnapshot) -> Unit) {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            body(plugin.core.snapshot() ?: error("the content did not load"))
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    @Tag("validateContent")
    fun `the built-in species load without a diagnostic`() {
        withContent { snapshot ->
            val found = snapshot.diagnostics.map { "${it.code.id} ${it.source.file}: ${it.message}" }
            assertEquals(emptyList<String>(), found)
            assertEquals(species.map { NamespacedId.of(it) }.toSet(), snapshot.species.keys)
            assertEquals(species.map { NamespacedId.of(it) }.toSet(), snapshot.behaviors.keys)
            assertTrue("grain" in snapshot.tags.items, snapshot.tags.items.toString())
            assertTrue("predator" in snapshot.tags.entities, snapshot.tags.entities.toString())
        }
    }

    @Test
    @Tag("validateContent")
    fun `the merged tree of every built-in species is as the golden file says`() {
        withContent { snapshot ->
            species.forEach { id ->
                val lines = mutableListOf<String>()
                render("species/$id", snapshot.files.getValue("species/$id"), "", lines)
                GoldenFile.assertMatches("species-$id.txt", lines.joinToString("\n", postfix = "\n"))
            }
        }
    }

    @Test
    @Tag("R-BHV-05")
    fun `S-01 a built-in cow stands, lies down to chew, dozes and stands up`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 5)
            world.add("cow", behavior(snapshot, "cow"), animalValues())
            repeat(12_000) { world.tick() }
            // It lies down to chew, dozes, and stands up after the rest of 2m..4m (R-BHV-05, S-01).
            val wanted =
                listOf(
                    "cow activity: activity/graze -> activity/rest/chew",
                    "cow activity: activity/rest/chew -> activity/rest/doze",
                    "cow posture: posture/lie -> posture/stand",
                )
            assertTrue(isSubsequence(wanted, world.journal), world.text())
            GoldenFile.assertMatches("scenario-s01.txt", world.text())
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `the wander state of a built-in animal has the wander goal, or the animal never moves`() {
        withContent { snapshot ->
            val wander = behavior(snapshot, "cow").states["activity/wander"]
            assertEquals("wander", wander?.goal?.name)
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `a cow told to idle and then resting starts its rest from chewing, not from the doze it left`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 5)
            world.add("cow", behavior(snapshot, "cow"), animalValues())
            val cow = world.animal("cow")
            repeat(20_000) {
                if (cow.runtime.activePath("activity") == "activity/rest/doze") return@repeat
                world.tick()
            }
            assertTrue(cow.runtime.activePath("activity") == "activity/rest/doze", "the cow must doze first")
            cow.runtime.goto("activity", "idle")
            var rested: String? = null
            repeat(20_000) {
                if (rested == null) {
                    world.tick()
                    rested = cow.runtime.activePath("activity")?.takeIf { it.startsWith("activity/rest") }
                }
            }
            assertEquals("activity/rest/chew", rested)
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `a lone cow with no needs grazes, walks and rests in turn, and resting is not most of its time`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 11)
            world.add("cow", behavior(snapshot, "cow"), animalValues())
            var grazing = 0
            var walking = 0
            var resting = 0
            repeat(36_000) {
                world.tick()
                val path =
                    world
                        .animal("cow")
                        .runtime
                        .activePath("activity")
                        .orEmpty()
                when {
                    path == "activity/graze" -> grazing++
                    path == "activity/wander" -> walking++
                    path.startsWith("activity/rest") -> resting++
                }
            }
            assertTrue(grazing > 0 && walking > 0 && resting > 0, "graze $grazing, wander $walking, rest $resting")
            assertTrue(resting < 18_000, "rest $resting of 36000 ticks")
        }
    }

    @Test
    @Tag("R-BHV-05")
    fun `S-02 a hit makes a chewing horse flee in fear and it chews again after the flight`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 7)
            world.add("horse", behavior(snapshot, "horse"), animalValues())
            var waited = 0
            while (world.animal("horse").runtime.activePath("activity") != "activity/rest/chew" && waited++ < 6000) {
                world.tick()
            }
            assertEquals("activity/rest/chew", world.animal("horse").runtime.activePath("activity"), world.text())

            // The fear of the trigger is an emotion; the mood region follows it in the core, not in this simulation.
            world.tick(mapOf("horse" to listOf(BehaviorEvent("damaged"))))
            assertEquals("activity/flee", world.animal("horse").runtime.activePath("activity"))

            world.ticks(200)
            assertEquals("activity/rest/chew", world.animal("horse").runtime.activePath("activity"), world.text())
            GoldenFile.assertMatches("scenario-s02.txt", world.text())
        }
    }

    private fun behavior(
        snapshot: CoreSnapshot,
        id: String,
    ) = snapshot.behaviors[NamespacedId.of(id)] ?: error("no behavior of $id")

    private fun animalValues(): Map<String, Any?> =
        mapOf(
            "need(hunger)" to 0.0,
            "need(thirst)" to 0.0,
            "need(energy)" to 0.3,
            "night" to false,
            "sheltered" to true,
            "ridden" to false,
            "bravery" to 0.4,
            "curiosity" to 0.5,
            "sociability" to 0.8,
            "block_below" to "grass_block",
        )

    private fun isSubsequence(
        wanted: List<String>,
        lines: List<String>,
    ): Boolean {
        val rest = lines.iterator()
        return wanted.all { step -> rest.asSequence().any { it.endsWith(step) } }
    }

    private fun render(
        key: String,
        node: RawNode,
        indent: String,
        out: MutableList<String>,
    ) {
        when (node) {
            is ScalarNode -> {
                out += "$indent$key: ${node.value}"
            }

            is ListNode -> {
                out += "$indent$key:"
                node.items.forEach { render("-", it, "$indent  ", out) }
            }

            is MapNode -> {
                out += "$indent$key:"
                node.entries.forEach { (name, entry) -> render(name, entry.value, "$indent  ", out) }
            }
        }
    }
}
