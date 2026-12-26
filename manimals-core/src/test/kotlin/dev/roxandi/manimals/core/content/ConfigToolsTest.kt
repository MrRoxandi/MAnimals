package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.BehaviorState
import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.behavior.ThreadsOfTest
import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.species.SpeciesCompiler
import dev.roxandi.manimals.core.species.registerSpecies
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.testkit.GoldenFile
import dev.roxandi.quill.core.SchemaRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ConfigToolsTest {
    @TempDir
    lateinit var root: Path

    private val schemas = SchemaRegistry(GAME_VALUES) { false }.apply { registerSpecies() }

    private fun loader() =
        ContentLoader(listOf(DirectoryContentSource(root)), schemas, SpeciesCompiler(), dataRoot = root)

    @Test
    @Tag("R-CFG-13")
    fun `only reload upgrades tags and diet, preserving comments and the exact original`() {
        val original = Path.of("src/test/resources/legacy/bird.yml").readText()
        val file = root.resolve("species/farm/bird.yml").createParentDirectories()
        file.writeText(original)
        val loader = loader()
        assertFalse(loader.validate().failed)
        assertEquals(original, file.readText())
        assertFalse(root.resolve(".backup").exists())
        assertFalse(loader.reload().failed)
        val expected =
            original
                .replace("version: 1", "version: 2")
                .replace("[prey", "['#prey'")
                .replace("'grain'", "'#grain'")
        assertEquals(expected, file.readText())
        assertFalse(loader.reload().failed)
        val backup =
            Files.walk(root.resolve(".backup")).use { paths -> paths.filter { Files.isRegularFile(it) }.toList() }
        assertTrue(backup.single().endsWith("species/farm/bird.yml"))
        assertEquals(original, backup.single().readText())
    }

    @Test
    @Tag("R-CFG-13")
    fun `a backup failure stops publication and leaves the old source intact`() {
        val file = root.resolve("templates/base.yml").createParentDirectories()
        file.writeText("config-version: 1\ntags: [herd]")
        root.resolve(".backup").writeText("blocked")
        val report = loader().reload()
        assertTrue(report.failed)
        assertEquals("config-version: 1\ntags: [herd]", file.readText())
    }

    @Test
    @Tag("R-CFG-13")
    fun `failed loads leave other files and future versions alone`() {
        val file = root.resolve("templates/base.yml").createParentDirectories()
        val original = "# before\r\n{abstract: true, tags: [herd]} # after\r\n"
        file.writeText(original)
        val invalid = root.resolve("species/bad.yml").createParentDirectories()
        invalid.writeText("body: {}")
        val loader = loader()
        assertTrue(loader.reload().failed)
        assertEquals(original, file.readText())
        invalid.writeText("config-version: 99\nbody: { type: HORSE, movement: ground }")
        assertTrue(loader.validate().failed)
        assertTrue(loader.reload().failed)
        assertFalse(root.resolve(".backup").exists())
        Files.delete(invalid)
        assertFalse(loader.reload().failed)
        assertEquals("# before\r\n{config-version: 2, abstract: true, tags: ['#herd']} # after\r\n", file.readText())
    }

    @Test
    fun `registry exports include addon states and a golden JSON schema`() {
        val registry = CoreRegistries()
        registry.behaviorStates.register(
            object : BehaviorStateType {
                override val id = NamespacedId.of("farm", "peck")

                override fun create(params: Map<String, String>): BehaviorState = error("not executed")
            },
        )
        val sample = SchemaRegistry(hasFeature = { false }).apply { schema("sample") { key("name", text()) } }
        exportSchemas(root, sample)
        GoldenFile.assertMatches("sample.schema.json", root.resolve(".schema/sample.json").readText())
        exportReference(root, registry)
        val reference = root.resolve("docs/dsl.md").readText()
        assertTrue("farm:peck" in reference && "animation" in reference && "name" in reference)
        for ((word, status) in mapOf(
            "farm:peck" to "supported",
            "birth" to "reserved",
            "owner_near" to "requires_module",
            "crop" to "requires_provider",
            "mount" to "requires_module",
            "throw_rider" to "requires_module: riding",
            "home" to "requires_module: stations (legacy), ownership (named profiles)",
        )) {
            assertTrue(reference.lines().any { "`$word(" in it && status in it }, word)
        }
    }

    @Test
    fun `starter fills an incomplete template, validates and never replaces an existing species`() {
        val template = root.resolve("templates/base.yml").createParentDirectories()
        template.writeText("abstract: true\nbody: { movement: ground }")
        val loader = loader()
        val files = checkNotNull(loader.reload().snapshot).files
        newSpecies(root, files, "farm/ox", "base")
        assertFalse(loader.validate().failed)
        val ox = checkNotNull(loader.reload().snapshot).species.getValue(NamespacedId.of("farm/ox"))
        assertEquals(listOf("base"), ox.templates)
        assertThrows(IOException::class.java) { newSpecies(root, files, "farm/ox", "base") }
        assertThrows(IllegalArgumentException::class.java) { newSpecies(root, files, "../bad", "base") }
        assertThrows(IllegalArgumentException::class.java) { newSpecies(root, files, "bad", "unknown") }
    }

    @Test
    @Tag("R-CFG-14")
    fun `extract round trips a literal and preserves existing translations and comments`() {
        val file = root.resolve("species/cow.yml").createParentDirectories()
        file.writeText("name: 'Farmer''s cow' # pet\nbody: { type: COW, movement: ground }\n")
        val lang = root.resolve("lang/en.yml").createParentDirectories()
        lang.writeText("# existing\nwelcome: Welcome\n")
        val loader = loader()
        val before = checkNotNull(loader.reload().snapshot)
        val migrated = lang.readText()
        assertTrue(migrated.startsWith("# existing\nconfig-version: 1\nwelcome: Welcome"))
        assertEquals(1, extractLanguage(root, Localization.of(before.files)))
        assertTrue("species.cow.name" in file.readText() && "# pet" in file.readText())
        assertTrue(lang.readText().startsWith(migrated))
        val snapshot = checkNotNull(loader.reload().snapshot)
        val localization = Localization.of(snapshot.files)
        assertEquals("Farmer's cow", localization.find("species.cow.name", Locale.FRENCH))
        assertEquals(0, extractLanguage(root, localization))
    }

    @Test
    @Tag("R-CFG-14")
    fun `behavior labels move but keys, variables and template parameters stay intact`() {
        val file = root.resolve("behaviors/talk.yml").createParentDirectories()
        file.writeText(
            """
            on_enter:
              - message{text=hello} @players
              - { mechanic: actionbar, text: Welcome }
              - { mechanic: emote, icon: smile }
              - { mechanic: animation, name: nod }
              - { mechanic: message, text: known }
              - { mechanic: message, text: '${'$'}{player}' }
            """.trimIndent(),
        )
        val lang = Localization(mapOf("ru" to mapOf("known" to "known")))
        assertEquals(3, extractLanguage(root, lang))
        val edited = file.readText()
        assertTrue("message{text=behaviors.talk.on_enter.0.text} @players" in edited)
        assertTrue("name: nod" in edited && "text: known" in edited && "\${player}" in edited)
        assertTrue("behaviors.talk.on_enter.2.icon" in edited)
        assertEquals(0, extractLanguage(root, lang))
    }

    @Test
    fun `dev mode reloads on the server scheduler and stops when disabled`() {
        var repeat: (() -> Unit)? = null
        val scheduler =
            object : AnimalScheduler by ThreadsOfTest() {
                override fun runGlobalRepeating(
                    period: Long,
                    task: () -> Unit,
                ) {
                    check(repeat == null)
                    repeat = task
                }
            }
        val dev = DevMode(root, scheduler) { error(it) }
        var count = 0
        dev.configure(false) { count++ }
        assertEquals(null, repeat)
        dev.configure(true) { count++ }
        val scan = checkNotNull(repeat)
        root.resolve("config.yml").writeText("dev-mode: true")
        scan()
        scan()
        assertEquals(1, count)
        dev.configure(false) { count++ }
        Files.delete(root.resolve("config.yml"))
        scan()
        scan()
        assertEquals(1, count)
    }

    @Test
    fun `dev-mode requires a boolean and a failed reload retains the live settings`() {
        val file = root.resolve("config.yml")
        val loader =
            ContentLoader(emptyList(), schemas, config = { file.readText() }, dataRoot = root)
        file.writeText("dev-mode: true # local")
        assertTrue(checkNotNull(loader.reload().snapshot).devMode)
        assertEquals("config-version: 1\ndev-mode: true # local", file.readText())
        file.writeText("dev-mode: yes")
        assertTrue(loader.reload().failed)
        assertTrue(checkNotNull(loader.snapshot()).devMode)
        file.writeText("dev-mode: false")
        assertFalse(checkNotNull(loader.reload().snapshot).devMode)
    }

    @Test
    fun `file watcher waits for a stable edit and ignores its outputs`() {
        val watcher = ContentChanges(root)
        root.resolve(".schema/test.json").createParentDirectories().writeText("{}")
        assertFalse(watcher.changed())
        val file = root.resolve("packs/demo/species/test.yml").createParentDirectories()
        file.writeText("name: test")
        assertFalse(watcher.changed())
        file.writeText("name: new test")
        assertFalse(watcher.changed())
        assertTrue(watcher.changed())
        assertFalse(watcher.changed())
        Files.delete(file)
        assertFalse(watcher.changed())
        assertTrue(watcher.changed())
    }
}
