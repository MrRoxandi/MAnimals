package dev.roxandi.manimals.testkit

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class GoldenFileTest {
    @TempDir
    lateinit var dir: Path

    private fun check(
        actual: String,
        update: Boolean = false,
    ) = GoldenFile.assertMatches("a/b.txt", actual, dir, update)

    @Test
    fun `no golden file — fails and writes nothing`() {
        val error = assertThrows(AssertionError::class.java) { check("one\n") }

        assertTrue("golden.update" in error.message.orEmpty())
        assertTrue(!dir.resolve("a/b.txt").exists())
    }

    @Test
    fun `different text — fails with the first different line`() {
        check("one\ntwo\n", update = true)

        val error = assertThrows(AssertionError::class.java) { check("one\n2\n") }

        assertTrue("line 2" in error.message.orEmpty(), error.message)
        assertEquals("one\ntwo\n", dir.resolve("a/b.txt").readText())
    }

    @Test
    fun `update flag — rewrites the file, then it matches`() {
        check("one\n", update = true)
        check("two\n", update = true)

        check("two\n")
        assertEquals("two\n", dir.resolve("a/b.txt").readText())
    }

    @Test
    fun `only line endings differ — matches`() {
        check("one\n", update = true)
        dir.resolve("a/b.txt").writeText("one\r\n")

        check("one\n")
        check("one\r\n")
    }
}
