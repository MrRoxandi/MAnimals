package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Duration

private const val FILE = "species/test.yml"

private fun lines(vararg lines: String) = lines.joinToString("\n")

@Tag("R-CFG-01")
class YamlLoaderTest {
    private fun root(text: String): RawNode {
        val result = YamlLoader.load(FILE, text)
        assertEquals(emptyList<Diagnostic>(), result.diagnostics)
        return checkNotNull(result.root)
    }

    private fun map(text: String) = root(text) as MapNode

    private fun error(text: String): Diagnostic {
        val result = YamlLoader.load(FILE, text)
        assertNull(result.root)
        val diagnostic = result.diagnostics.single()
        assertEquals("MA-CFG-001", diagnostic.code.id)
        assertEquals(Severity.ERROR, diagnostic.severity)
        assertEquals(FILE, diagnostic.source.file)
        return diagnostic
    }

    private fun assertAt(
        line: Int,
        column: Int,
        diagnostic: Diagnostic,
    ) = assertEquals(SourcePos(FILE, line, column), diagnostic.source, diagnostic.message)

    @Test
    fun `every example config loads without diagnostics`() {
        val files = Fixtures.all()
        assertTrue(files.size >= 11, files.keys.toString())
        files.forEach { (name, text) ->
            val result = YamlLoader.load(name, text)
            assertEquals(emptyList<Diagnostic>(), result.diagnostics, name)
            assertTrue(result.root is MapNode, name)
        }
    }

    @Test
    fun `yes, no, on and off are strings, core types are kept`() {
        val list = map("a: [on, yes, no, off, true, False, null, ~, 12, 0x1A, 1.5, 4/h, '1', \"true\"]")["a"]
        val types = (list as ListNode).items.map { (it as ScalarNode).type }
        val expected =
            List(4) { ScalarType.STRING } +
                List(2) { ScalarType.BOOL } +
                List(2) { ScalarType.NULL } +
                List(2) { ScalarType.INT } +
                ScalarType.FLOAT +
                List(3) { ScalarType.STRING }
        assertEquals(expected, types)
        assertEquals(setOf("on", "yes"), map("on: 1\nyes: 2").entries.keys)
    }

    @Test
    fun `nodes and keys remember line and column`() {
        val node =
            map(
                """
                # comment
                id: horse
                body:
                  type: HORSE
                list:
                  - { name: "ы😀", n: 1 }
                  -   second
                """.trimIndent(),
            )

        fun at(
            line: Int,
            column: Int,
        ) = SourcePos(FILE, line, column)
        assertEquals(at(2, 1), node.pos)
        assertEquals(
            at(2, 1),
            node.entries
                .getValue("id")
                .key.pos,
        )
        assertEquals(at(2, 5), node["id"]!!.pos)
        val body = node["body"] as MapNode
        assertEquals(at(4, 3), body.pos)
        assertEquals(at(4, 9), body["type"]!!.pos)
        val list = node["list"] as ListNode
        assertEquals(at(6, 3), list.pos)
        val first = list.items[0] as MapNode
        assertEquals(at(6, 5), first.pos)
        // Columns count characters, not UTF-16 units.
        assertEquals(
            at(6, 19),
            first.entries
                .getValue("n")
                .key.pos,
        )
        assertEquals(at(7, 7), list.items[1].pos)
        assertEquals("species/test.yml:7:7", list.items[1].pos.toString())
    }

    @Test
    fun `an empty file has no root and no diagnostics`() {
        listOf("", "  \n", "# only a comment\n").forEach {
            assertEquals(YamlResult(null, emptyList()), YamlLoader.load(FILE, it))
        }
    }

    @Test
    fun `a byte order mark is ignored`() {
        assertEquals(
            SourcePos(FILE, 1, 1),
            map("\uFEFFa: 1")
                .entries
                .getValue("a")
                .key.pos,
        )
    }

    @Test
    fun `aliases share the node`() {
        val node = map(lines("a: &x [1]", "b: *x", "c: &s text", "d: *s"))
        assertSame(node["a"], node["b"])
        assertSame(node["c"], node["d"])
    }

    @Test
    fun `syntax errors point at the place`() {
        assertAt(2, 8, error("a: 1\nb: [1, }"))
        assertAt(1, 5, error("a: b: c"))
        error("a: \"open")
        error("a:\n\tb: 1")
        error("%YAML 99999999999999999999.1\n---\na: 1")
        error("""a: "\UFFFFFFFF" """)
        assertAt(2, 4, error("a: 1\nb: \u0007"))
        // The byte order mark does not take a column.
        assertAt(1, 4, error("\uFEFFa: \u0007"))
        assertAt(501, 6, error("key: value\n".repeat(500).replace("key", "k") + "k: 😀 \u0007"))
    }

    @Test
    fun `braces in plain text get a hint about quotes`() {
        val diagnostic = error("size: weighted{a: 3, b: 1}")
        assertTrue(diagnostic.hint!!.contains("quote"))
        assertNull(error("a: b: c").hint)
    }

    @Test
    fun `constructs that configs cannot use are reported`() {
        assertAt(2, 1, error("a: 1\na: 2"))
        assertAt(1, 3, error("? [a]\n: 1"))
        assertAt(1, 4, error("a: !!java.io.File x"))
        assertAt(1, 4, error("a: !important [1]"))
        assertAt(1, 4, error("a: !x {b: 1}"))
        assertAt(2, 1, error("a: 1\n---\nb: 2"))
        assertAt(1, 4, error("a: *missing"))
        assertAt(1, 8, error("a: &x [*x]"))
        assertAt(2, 8, error("a: &x 1\nb: &x [*x]"))
    }

    @Test
    fun `deep nesting, alias bombs and huge files are rejected quickly`() {
        assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            error("[".repeat(200_000))
            error("- ".repeat(200_000) + "x")
            error("{a: ".repeat(200_000))

            val bomb =
                buildString {
                    appendLine("a0: &a0 [x, x, x, x, x, x, x, x, x, x]")
                    for (i in 1..9) appendLine("a$i: &a$i [" + List(10) { "*a${i - 1}" }.joinToString() + "]")
                }
            assertTrue(error(bomb).message.contains("nodes"))

            // Each anchor is shallow, but the chain of aliases is not.
            val chain =
                buildString {
                    appendLine("a0: &a0 x")
                    for (i in 1..100) appendLine("a$i: &a$i [*a${i - 1}]")
                }
            assertTrue(error(chain).message.contains("nested"))

            error("a: " + "x".repeat(4_000_000))
        }
        root("[".repeat(60) + "]".repeat(60))
    }

    @Test
    fun `no input makes the loader throw`() {
        val punctuation = """a : - [ ] { } &x *x ! " ' > | ? , # % \ << --- ... @ ` \x \u""".split(' ')
        val pieces = punctuation + listOf(" ", "\n", "\t", "\u0000", "\uD800")
        val random = SeededRandom(1)
        repeat(20_000) {
            val text = List(random.nextInt(30)) { pieces[random.nextInt(pieces.size)] }.joinToString("")
            val result = YamlLoader.load(FILE, text)
            assertTrue(result.root == null || result.diagnostics.isEmpty(), text)
        }
    }
}
