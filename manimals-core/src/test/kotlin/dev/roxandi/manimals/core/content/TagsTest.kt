package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.core.items.CoreItemProviders
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.testkit.FakeItemProvider
import dev.roxandi.quill.core.SchemaRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

private const val FARM = "farm"

@Tag("R-PRD-01")
@Tag("R-BRG-03")
class TagsTest {
    private val providers: ItemProviders =
        CoreItemProviders().apply {
            register(FakeItemProvider(FARM, setOf("corn", "barley")))
        }

    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun load(vararg files: Pair<String, String>): Pair<Tags, List<Diagnostic>> {
        val trees = LinkedHashMap<String, MapNode>()
        val diagnostics = mutableListOf<Diagnostic>()
        files.forEach { (id, text) ->
            val root = YamlLoader.load("tags/$id.yml", text.trimIndent() + "\n").root as MapNode
            trees[id] = root
        }
        return TagResolver(providers, diagnostics).resolve(trees) to diagnostics
    }

    @Test
    fun `an item tag expands through every provider, nested tags included`() {
        val (tags, diagnostics) =
            load(
                "items" to
                    """
                    grain:
                      - minecraft:wheat
                      - farm:corn
                      - "#seeds"
                    seeds:
                      - minecraft:wheat_seeds
                      - farm:barley
                    """,
            )

        assertTrue(diagnostics.isEmpty(), diagnostics.toString())
        assertEquals(
            setOf("minecraft:wheat", "farm:corn", "minecraft:wheat_seeds", "farm:barley"),
            tags.items["grain"],
        )
        assertEquals(setOf("minecraft:wheat_seeds", "farm:barley"), tags.items["seeds"])
    }

    @Test
    fun `a ration takes item tags and items of any provider`() {
        val (tags, diagnostics) =
            load(
                "items" to
                    """
                    grain: [minecraft:wheat]
                    meat: [minecraft:beef]
                    """,
                "diet" to
                    """
                    grain: [grain, farm:corn]
                    meat: [meat]
                    mixed: ["#grain", meat]
                    """,
            )

        assertTrue(diagnostics.isEmpty(), diagnostics.toString())
        assertEquals(setOf("minecraft:wheat", "farm:corn"), tags.diet["grain"])
        assertEquals(setOf("minecraft:beef"), tags.diet["meat"])
        assertEquals(setOf("minecraft:wheat", "farm:corn", "minecraft:beef"), tags.diet["mixed"])
    }

    @Test
    fun `an entry of an absent plugin is MA-CFG-030 and is skipped`() {
        val (tags, diagnostics) =
            load(
                "items" to
                    """
                    grain:
                      - minecraft:wheat
                      - craftengine:farm:rice
                    """,
            )

        assertEquals(setOf("minecraft:wheat"), tags.items["grain"])
        val diagnostic = diagnostics.single()
        assertEquals(DiagnosticCode.MISSING_PLUGIN, diagnostic.code)
        assertEquals(3, diagnostic.pos.line)
    }

    @Test
    fun `an unknown item of a present provider is an error with its position`() {
        val (tags, diagnostics) =
            load("items" to "grain:\n  - farm:wheat\n")

        assertEquals(emptySet<String>(), tags.items["grain"])
        val diagnostic = diagnostics.single()
        assertEquals(DiagnosticCode.WRONG_VALUE, diagnostic.code)
        assertEquals(2, diagnostic.pos.line)
    }

    @Test
    fun `an entry without a provider is an error`() {
        val (_, diagnostics) = load("items" to "grain: [wheat]\n")

        assertEquals(DiagnosticCode.WRONG_VALUE.id, diagnostics.single().code.id)
    }

    @Test
    fun `an unknown nested tag is an error with its position`() {
        val (_, diagnostics) =
            load(
                "items" to
                    """
                    grain:
                      - "#seed"
                    """.trimIndent(),
            )

        val diagnostic = diagnostics.single()
        assertEquals(DiagnosticCode.WRONG_VALUE, diagnostic.code)
        assertEquals(2, diagnostic.pos.line)
    }

    @Test
    fun `a tag that contains itself is an error once`() {
        val (tags, diagnostics) =
            load(
                "items" to
                    """
                    a: ["#b"]
                    b: ["#a"]
                    """,
            )

        assertTrue(tags.items["a"].orEmpty().isEmpty())
        assertEquals(1, diagnostics.count { it.code == DiagnosticCode.WRONG_VALUE })
        assertTrue(diagnostics.single().message.contains("itself"), diagnostics.single().message)
    }

    @Test
    fun `a tag that is not a list is an error`() {
        val (_, diagnostics) = load("items" to "grain: wheat\n")

        assertEquals(DiagnosticCode.WRONG_VALUE, diagnostics.single().code)
    }

    @Test
    fun `a tag entry that is not a text is an error`() {
        val (_, diagnostics) = load("items" to "grain:\n  - {a: b}\n")

        assertEquals(DiagnosticCode.WRONG_VALUE, diagnostics.single().code)
    }

    @Test
    fun `an entity of another plugin is an entry of an absent provider`() {
        val (tags, diagnostics) = load("entities" to "mobs: [craftengine:goblin, minecraft:wolf]\n")

        assertEquals(setOf("wolf"), tags.entities["mobs"])
        assertEquals(DiagnosticCode.MISSING_PLUGIN, diagnostics.single().code)
    }

    @Test
    fun `a ration that names an unknown item tag is an error`() {
        val (_, diagnostics) = load("diet" to "grain: [seeds]\n")

        assertEquals(DiagnosticCode.WRONG_VALUE, diagnostics.single().code)
    }

    @Test
    fun `entity tags keep the type without the namespace and name it back`() {
        val (tags, diagnostics) =
            load(
                "entities" to
                    """
                    predator:
                      - minecraft:wolf
                      - minecraft:fox
                      - "#farm"
                    farm:
                      - cow
                    """,
            )

        assertTrue(diagnostics.isEmpty(), diagnostics.toString())
        assertEquals(setOf("wolf", "fox", "cow"), tags.entities["predator"])
        assertEquals(setOf("predator"), tags.ofEntity("wolf"))
        assertEquals(emptySet<String>(), tags.ofEntity("sheep"))
    }

    @Test
    fun `a tag file that is not one of the three is reported and not read`() {
        val (_, diagnostics) = load("colours" to "red: [minecraft:poppy]\n")

        assertEquals(DiagnosticCode.IGNORED_FILE, diagnostics.single().code)
    }

    @Test
    fun `the snapshot of a load carries the tags`() {
        val file =
            ContentFile(
                "tags",
                "items",
                "grain: [minecraft:wheat]\n",
                FileOrigin.BUILTIN,
            )
        val loader =
            ContentLoader(
                listOf(ContentSource { listOf(file) }),
                SchemaRegistry(GAME_VALUES, hasFeature = { false }),
            )
        val report = loader.reload()

        assertFalse(report.failed, report.diagnostics.toString())
        assertEquals(
            setOf("minecraft:wheat"),
            report.snapshot
                ?.tags
                ?.items
                ?.get("grain"),
        )
    }
}
