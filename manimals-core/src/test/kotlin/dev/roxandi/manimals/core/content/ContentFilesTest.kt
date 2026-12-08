package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.core.command.MaCommand
import dev.roxandi.manimals.engine.config.SchemaRegistry
import dev.roxandi.manimals.engine.config.ValueType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

class ContentFilesTest {
    @TempDir
    lateinit var root: Path

    private fun file(
        path: String,
        text: String,
    ) {
        val target = root.resolve(path)
        target.parent?.createDirectories()
        target.writeText(text.trimIndent())
    }

    private fun loader(schemas: SchemaRegistry = SchemaRegistry { false }) =
        ContentLoader(listOf(DirectoryContentSource(root)), schemas)

    private fun nameSchema() = SchemaRegistry { false }.apply { section("name", ValueType.TEXT, required = true) }

    private fun LoadReport.found() = diagnostics.map { "${it.code.id} ${it.source.file}" }

    @Test
    fun `species schemas do not apply to templates, behaviors and abstract species`() {
        file("templates/base.yml", "abstract: true\nextends: []")
        file("species/animal.yml", "abstract: true")
        file("species/horse.yml", "extends: base\nname: horse")
        file("behaviors/grazer.yml", "regions: {}")
        file("cosmetics/saddle.yml", "slot: saddle")
        val report = loader(nameSchema()).reload()
        assertEquals(emptyList<String>(), report.found())
    }

    @Test
    fun `a species still has to match its schema`() {
        file("species/horse.yml", "title: horse")
        val report = loader(nameSchema()).reload()
        assertTrue("MA-CFG-022 species/horse.yml" in report.found(), report.found().toString())
    }

    @Test
    fun `a file that is not a map of keys is an error`() {
        file("species/list.yml", "- just\n- a list")
        file("behaviors/word.yml", "hello")
        val report = loader().reload()
        assertTrue(report.failed)
        assertEquals(
            setOf("MA-CFG-021 species/list.yml", "MA-CFG-021 behaviors/word.yml"),
            report.found().toSet(),
        )
    }

    @Test
    fun `an empty file and a yaml extension are warnings`() {
        file("species/empty.yml", "# switched off")
        file("species/horse.yaml", "name: horse")
        val report = loader().reload()
        assertFalse(report.failed)
        assertEquals(
            setOf("MA-CFG-003 species/empty.yml", "MA-CFG-003 species/horse.yaml"),
            report.found().toSet(),
        )
    }

    @Test
    fun `validate tells that keys are not checked yet`() {
        val loader = loader()
        val command = MaCommand(loader::reload, loader::validate) { 0 }
        assertTrue(command.handle(listOf("validate")).any { "not checked" in it })
        val checked = loader(nameSchema())
        val other = MaCommand(checked::reload, checked::validate) { 0 }
        assertFalse(other.handle(listOf("validate")).any { "not checked" in it })
    }
}
