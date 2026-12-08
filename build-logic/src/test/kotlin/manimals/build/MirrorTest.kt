package manimals.build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class MirrorTest {
    @TempDir
    lateinit var dir: File

    private fun file(
        path: String,
        text: String,
    ) = dir.resolve(path).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    @Test
    fun `copies differ — they are rewritten and reported once`() {
        file("source/same.yml", "a")
        file("source/sub/changed.yml", "new")
        file("source/sub/added.yml", "b")
        file("copy/same.yml", "a")
        file("copy/sub/changed.yml", "old")
        val stale = file("copy/stale.yml", "c")

        val differed = mirror(dir.resolve("source"), dir.resolve("copy"))

        assertEquals(listOf("stale.yml", "sub/added.yml", "sub/changed.yml"), differed)
        assertEquals("new", dir.resolve("copy/sub/changed.yml").readText())
        assertEquals("b", dir.resolve("copy/sub/added.yml").readText())
        assertFalse(stale.exists())
        assertEquals(emptyList<String>(), mirror(dir.resolve("source"), dir.resolve("copy")))
    }

    @Test
    fun `no source directory — fails and keeps the copies`() {
        val copy = file("copy/a.yml", "a")

        assertThrows(IllegalArgumentException::class.java) { mirror(dir.resolve("source"), dir.resolve("copy")) }
        assertEquals("a", copy.readText())
    }
}
