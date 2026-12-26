package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.Fixtures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-CFG-02")
class IdResolverTest {
    private val diagnostics = mutableListOf<Diagnostic>()

    private fun resolve(
        path: String,
        text: String = "a: 1",
        pack: String? = null,
    ) = IdResolver.resolve(path, yaml(text, path), pack, diagnostics)

    @Test
    fun `the id is the path without the extension, with the prefix of the pack`() {
        assertEquals("horse", resolve("horse.yml"))
        assertEquals("fantasy/griffin", resolve("fantasy/griffin.yaml", "id: fantasy/griffin"))
        assertEquals("dragons:drake", resolve("drake.yml", "id: drake", "dragons"))
        assertEquals("dragons:drake", resolve("drake.yml", "id: dragons:drake", "dragons"))
        assertEquals("empty", IdResolver.resolve("empty.yml", null, null, diagnostics))
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `an id that differs from the path is MA-CFG-002 at the value`() {
        listOf("id: cow", "id: other:horse", "id: [horse]", "id: ~").forEach { text ->
            diagnostics.clear()
            assertNull(resolve("horse.yml", "a: 1\n$text"))
            assertEquals(listOf("MA-CFG-002"), diagnostics.codes(), text)
            assertEquals(SourcePos("horse.yml", 2, 5), diagnostics.single().pos)
        }
    }

    @Test
    fun `a path that leaves the folder or is not an id is refused`() {
        val paths =
            listOf(
                "../secret.yml",
                "a/../../b.yml",
                "./a.yml",
                "/etc/a.yml",
                "C:/a.yml",
                "a\\b.yml",
                "a//b.yml",
                "My Horse.yml",
                "horse.txt",
                ".yml",
                "...yml",
            )
        paths.forEach { path ->
            diagnostics.clear()
            assertNull(IdResolver.resolve(path, null, null, diagnostics), path)
            assertEquals(listOf("QL-CFG-021"), diagnostics.codes(), path)
            assertEquals(SourcePos(path, 1, 1), diagnostics.single().pos)
        }
        listOf("..", "a/b", "A", "", "manimals").forEach { pack ->
            diagnostics.clear()
            assertNull(resolve("horse.yml", pack = pack), pack)
            assertEquals(listOf("QL-CFG-021"), diagnostics.codes(), pack)
        }
    }

    @Test
    fun `the ids of the examples match their paths`() {
        Fixtures.all().filterKeys { !it.startsWith("packs/") }.forEach { (name, text) ->
            IdResolver.resolve(name.removePrefix("optional/").substringAfter('/'), yaml(text, name), null, diagnostics)
        }
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }
}
