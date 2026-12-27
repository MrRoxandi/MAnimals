package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.core.behavior.BehaviorContent
import dev.roxandi.manimals.core.behavior.coreBehaviorRegistries
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.species.SpeciesCompiler
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.testkit.VirtualClock
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SchemaRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

@Tag("R-CFG-15")
class ContentPacksTest {
    @TempDir
    lateinit var root: Path

    private fun write(
        path: String,
        text: String,
    ) {
        val file = root.resolve("packs/$path")
        file.parent.createDirectories()
        file.writeText(text)
    }

    private fun pack(
        id: String,
        extra: String = "",
    ) = write("$id/pack.yml", "id: $id\nversion: 1.2.0\n$extra")

    private fun zip(vararg entries: Pair<String, String>) {
        val path = root.resolve("packs").createDirectories().resolve("sky.zip")
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            for ((name, value) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun loader(vararg files: ContentFile) =
        ContentLoader(
            listOf(ContentSource { files.toList() }),
            SchemaRegistry(GAME_VALUES, hasFeature = { false }),
            dataRoot = root,
            plugins = { mapOf("manimals" to "0.4.0", "craftengine" to "1.0", "BetterModel" to "3.8.0") },
        )

    @Test
    fun `movement targets with and without the at sign warn in legacy packs and fail in strict packs`() {
        val states = CoreRegistries().behaviorStates
        val loader =
            ContentLoader(
                emptyList(),
                SchemaRegistry(GAME_VALUES, hasFeature = { false }),
                compiler = SpeciesCompiler(),
                behaviors =
                    BehaviorContent(
                        { inert, hasPlugin -> coreBehaviorRegistries(states, inert, hasPlugin) },
                        VirtualClock(),
                        { false },
                        { null },
                    ) {},
                dataRoot = root,
            )
        val moves = listOf("move_to", "look_at", "follow", "flee", "stop", "eat")
        for ((id, target) in listOf("plain" to "rider", "prefixed" to "@rider")) {
            pack(id)
            val actions = moves.joinToString { "'$it{target=$target}'" }
            write(
                "$id/species/horse.yml",
                """
                body: { type: HORSE, movement: ground }
                behavior:
                  regions:
                    activity:
                      states:
                        idle:
                          goal: follow{target=$target}
                          on_enter: [$actions, 'goal{name=follow,target=$target}', 'follow{target=@owner}']
                          after: 1h -> idle
                """.trimIndent(),
            )
        }
        val legacy = loader.reload()
        assertFalse(legacy.failed, legacy.diagnostics.toString())
        pack("plain", "strict: true")
        pack("prefixed", "strict: true")
        val strict = loader.validate()
        val expected = listOf(legacy to DiagnosticCode.RESERVED_WORD, strict to DiagnosticCode.UNKNOWN_ACTION)
        for (id in listOf("plain", "prefixed")) {
            val path = "packs/$id/species/horse.yml"
            for ((report, code) in expected) {
                val issues = report.diagnostics.filter { it.pos.file == path && it.code == code }
                assertEquals(moves.size + 2, issues.size, "$id $code: ${report.diagnostics}")
                assertTrue(issues.all { "\"@rider\"" in it.message && it.pos.line > 1 })
            }
        }
        assertTrue(strict.failed)
    }

    @Test
    fun `strict words follow the plugin minimum separately from the pack version`() {
        pack("older", "requires: {manimals: '>=0.2.0'}")
        pack("maximum", "requires: {manimals: '<=0.4.0'}")
        pack("modern", "requires: {MAnimals: '>=0.3.0'}")
        pack("current", "requires: {manimals: '0.4.0'}")
        pack("opted", "strict: true")
        val batch = ContentPacks(root.resolve("packs"), null, mutableListOf())
        batch.read { mapOf("manimals" to "0.4.0") }
        assertEquals(setOf("modern", "current", "opted"), batch.info.filterValues { it.strict }.keys)
    }

    @Test
    fun `without BetterModel a mixed pack loads vanilla content and leaves the model directory alone`() {
        root = root.resolve("MAnimals").createDirectories()
        pack("sky", "assets: {bettermodel: models/, craftengine: items/}")
        write("sky/species/cat.yml", "name: cat")
        write("sky/models/wing.bbmodel", "model")
        write("sky/items/gear.yml", "gear")
        pack("birds", "requires: {bettermodel: '*'}")
        write("birds/species/bird.yml", "name: bird")
        val loader =
            ContentLoader(
                emptyList(),
                SchemaRegistry(GAME_VALUES, hasFeature = { false }),
                dataRoot = root,
                plugins = { mapOf("CraftEngine" to "1.0") },
            )
        val models = root.resolveSibling("BetterModel")
        val snapshot = loader.reload().snapshot
        assertEquals(setOf("species/sky:cat"), snapshot?.files?.keys)
        assertFalse(models.exists())
        assertEquals("gear", root.resolveSibling("CraftEngine/resources/sky/configuration/gear.yml").readText())
        val old = models.resolve("models/old").createDirectories().resolve("wing.bbmodel")
        old.writeText("old")
        assertFalse(loader.validate().failed)
        assertFalse(loader.reload().failed)
        assertEquals("old", old.readText())
        assertFalse(models.resolve("models/sky").exists())
    }

    @Test
    fun `an installed external model blocks an ambiguous pack but the packs own path can reload`() {
        root = root.resolve("MAnimals").createDirectories()
        pack("north", "assets: {bettermodel: models/}")
        write("north/models/animals/wing.bbmodel", "first")
        val loader = loader()
        assertFalse(loader.reload().failed)
        assertFalse(loader.reload().failed)
        val external = root.resolveSibling("BetterModel/models/external").createDirectories()
        external.resolve("wing.bbmodel").writeText("other")
        assertTrue(loader.validate().failed)
        assertTrue(loader.reload().failed)
    }

    @Test
    fun `duplicate global model names fail before publishing or installing the second pack`() {
        root = root.resolve("MAnimals").createDirectories()
        pack("north", "assets: {bettermodel: models/}")
        write("north/models/animals/wing.bbmodel", "first")
        val loader = loader()
        val before = loader.reload().snapshot
        assertTrue(before != null)
        pack("south", "assets: {bettermodel: models/}")
        write("south/models/wing.bbmodel", "second")
        assertTrue(loader.validate().failed)
        assertTrue(loader.reload().failed)
        assertTrue(loader.snapshot() === before)
        assertFalse(root.resolveSibling("BetterModel/models/south/wing.bbmodel").exists())
    }

    @Test
    fun `missing dependencies cascade and skip broken content without blocking other packs`() {
        pack("base", "requires: {manimals: '>=0.5'}")
        pack("addon", "requires: {packs: {base: '>=1'}}")
        pack("absent", "requires: {unknown: '*'}")
        pack("cycle", "requires: {packs: {cycle: '*'}}")
        write("addon/species/broken.yml", "[")
        pack("ok", "requires: {manimals: '>=0.4', craftengine: '*'}")
        write("ok/species/bird.yml", "id: bird")
        val report = loader().reload()
        assertEquals(4, report.diagnostics.count { it.code.id == "MA-CFG-040" })
        assertEquals(setOf("species/ok:bird"), report.snapshot?.files?.keys)
    }

    @Test
    @Tag("R-CFG-08")
    fun `template and species patches follow priority then id and never patch owner files`() {
        pack("base")
        write("base/templates/bird.yml", "abstract: true\nweight: 2")
        write("base/species/duck.yml", "extends: [bird]\nname: original")
        pack("alpha", "priority: 2\nrequires: {packs: {base: '>=1.2'}}")
        pack("beta", "priority: 2")
        pack("last", "priority: 1")
        for (id in listOf("last", "alpha", "beta")) write("$id/patches/base/species/duck.yml", "name: $id")
        write("alpha/patches/base/templates/bird.yml", "weight: '*3'")
        write("alpha/patches/manimals/species/cow.yml", "name: changed")
        write("alpha/patches/manimals/species/cat.yml", "name: changed")
        val cow = root.resolve("species").createDirectories().resolve("cow.yml")
        cow.writeText("name: mine")
        val report =
            loader(
                ContentFile("species", "cow", cow.readText(), FileOrigin.SERVER),
                ContentFile("species", "cat", "name: builtin", FileOrigin.BUILTIN),
            ).reload()
        val files = checkNotNull(report.snapshot) { report.diagnostics }.files

        fun field(
            id: String,
            key: String,
        ) = (files.getValue("species/$id")[key] as ScalarNode).value

        assertEquals("beta", field("base:duck", "name"))
        assertEquals(6.0, field("base:duck", "weight").toDouble())
        assertEquals("mine", field("cow", "name"))
        assertTrue("config-version: 2" in cow.readText())
        val source = root.resolve("packs/base/species/duck.yml")
        assertEquals("extends: [bird]\nname: original", source.readText())
        assertEquals("changed", field("cat", "name"))
        assertEquals(1, report.diagnostics.count { it.code.id == "MA-CFG-041" })
    }

    @Test
    @Tag("R-CFG-08")
    fun `patch cannot redirect inheritance or reach a different species through an alias`() {
        pack("base")
        write("base/species/bird.yml", "name: bird")
        pack("addon")
        val loader = loader()
        val original = loader.reload().snapshot
        for (field in listOf("id", "extends+", "abstract!")) {
            write("addon/patches/base/species/bird.yml", "$field: other")
            assertTrue(loader.reload().failed)
            assertEquals(original, loader.snapshot())
        }
    }

    @Test
    fun `failed enable keeps marker and snapshot and a later successful enable restores dependants`() {
        pack("base")
        pack("addon", "requires: {packs: {base: '>=1'}}")
        write("addon/species/bird.yml", "name: addon")
        val loader = loader()
        assertFalse(loader.reload().failed)
        val disabled = loader.toggle("base", false)
        assertTrue(checkNotNull(disabled.snapshot).files.isEmpty())
        write("base/species/broken.yml", "[")
        assertTrue(loader.toggle("base", true).failed)
        assertEquals(disabled.snapshot, loader.snapshot())
        assertTrue(checkNotNull(loader.reload().snapshot).files.isEmpty())
        write("base/species/broken.yml", "name: repaired")
        assertEquals(
            2,
            loader
                .toggle("base", true)
                .snapshot
                ?.files
                ?.size,
        )
    }

    @Test
    fun `source and destination links cannot redirect file access`() {
        val outside = root.resolve("outside").createDirectories()
        root = root.resolve("MAnimals").createDirectories()
        pack("sky", "assets: {bettermodel: models/}")
        val link = root.resolve("packs/sky/models")
        assumeTrue(runCatching { Files.createSymbolicLink(link, outside) }.isSuccess, "symlink creation unavailable")
        val loader = loader()
        assertTrue(loader.reload().failed)
        Files.delete(link)
        write("sky/models/wing.bbmodel", "model")
        Files.createSymbolicLink(root.resolveSibling("BetterModel"), outside)
        assertTrue(loader.reload().failed)
        assertFalse(outside.resolve("models").exists())
    }

    @Test
    fun `zip assets are create only and validation does not install them`() {
        root = root.resolve("MAnimals").createDirectories()
        zip(
            "pack.yml" to "id: sky\nversion: 1.0\nassets: {bettermodel: models/, craftengine: items/}",
            "models/wing.bbmodel" to "model",
            "items/gear.yml" to "item",
            "items/bad.jar" to "ignored",
            "curves.yml" to "bite: [[0, 0], [1, 5]]",
        )
        val loader = loader()
        val model = root.resolveSibling("BetterModel").resolve("models/sky/wing.bbmodel")
        val item = root.resolveSibling("CraftEngine").resolve("resources/sky/configuration/gear.yml")
        assertFalse(loader.validate().failed)
        assertFalse(model.exists())
        assertEquals(
            5.0,
            loader
                .reload()
                .snapshot
                ?.curves
                ?.get("sky:bite")
                ?.at(1.0),
        )
        assertEquals("model", model.readText())
        assertEquals("item", item.readText())
        assertFalse(item.resolveSibling("bad.jar").exists())
        model.writeText("mine")
        assertFalse(loader.reload().failed)
        assertEquals("mine", model.readText())
    }

    @Test
    fun `unsafe paths duplicate ids and invalid manifests cannot publish or escape`() {
        root = root.resolve("MAnimals").createDirectories()
        val loader = loader()
        val original = loader.reload().snapshot
        for (path in listOf("../escape", "models/../../escape", "C:/escape", "x\\escape", "/escape", "x/aux.yml")) {
            zip("pack.yml" to "id: sky\nversion: 1", path to "bad")
            assertTrue(loader.reload().failed, path)
            assertEquals(original, loader.snapshot())
        }
        zip("pack.yml" to "id: sky\nversion: 1")
        pack("sky")
        assertTrue(loader.reload().failed)
        Files.delete(root.resolve("packs/sky.zip"))
        pack("sky", "assets: {bettermodel: ../models}")
        assertTrue(loader.reload().failed)
        assertFalse(root.resolve("escape").exists())
    }
}
