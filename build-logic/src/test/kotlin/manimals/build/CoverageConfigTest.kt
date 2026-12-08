package manimals.build

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CoverageConfigTest {
    private val config =
        CoverageConfig.parse(
            """
            # comment
            [default]
            line = 85
            branch = 75

            [modules."manimals-engine"]
            line = 95   # trailing comment
            branch = 90

            [modules."manimals-plugin"]
            line = 60

            [modules."manimals-modules".packages."*.domain"]
            line = 96
            branch = 91

            [excluded]
            modules = ["manimals-testkit", "manimals-benchmarks"]
            classes = ["*.Generated*", "*BuildConfig*"]
            """.trimIndent(),
        )

    @Test
    fun `unlisted module gets the default`() {
        assertEquals(Threshold(85, 75), config.threshold("manimals-core"))
    }

    @Test
    fun `module section overrides the default key by key`() {
        assertEquals(Threshold(95, 90), config.threshold("manimals-engine"))
        assertEquals(Threshold(60, 75), config.threshold("manimals-plugin"))
    }

    @Test
    fun `package section is separate from the module threshold`() {
        assertEquals(mapOf("*.domain" to Threshold(96, 91)), config.packageThresholds("manimals-modules"))
        assertEquals(Threshold(85, 75), config.threshold("manimals-modules"))
        assertEquals(emptyMap<String, Threshold>(), config.packageThresholds("manimals-engine"))
    }

    @Test
    fun `exclusions are read as lists`() {
        assertEquals(listOf("manimals-testkit", "manimals-benchmarks"), config.excludedModules)
        assertEquals(listOf("*.Generated*", "*BuildConfig*"), config.excludedClasses)
    }

    @Test
    fun `typos fail instead of falling back to the default`() {
        val base = "[default]\nline = 85\nbranch = 75\n"
        listOf(
            "[modules.\"a\"]\nlin = 95",
            "[module.\"a\"]\nline = 95",
            "[modules.\"a\"]\nline = high",
            "[modules.\"a\"]\nline = 101",
            "[excluded]\nmodule = [\"a\"]",
        ).forEach { broken ->
            assertThrows(RuntimeException::class.java, { CoverageConfig.parse(base + broken) }, broken)
        }
        assertThrows(IllegalArgumentException::class.java) { CoverageConfig.parse("[default]\nline = 85") }
    }

    @Test
    fun `module without tests and unknown module name are reported`(
        @TempDir root: File,
    ) {
        fun module(
            name: String,
            file: String,
            text: String,
        ) = name to root.resolve(name).also { it.resolve(file).apply { parentFile.mkdirs() }.writeText(text) }

        val problems =
            config.problems(
                mapOf(
                    module("manimals-engine", "src/test/kotlin/A.kt", "@Test fun a() = Unit"),
                    module("manimals-plugin", "src/testDb/java/B.java", "@ParameterizedTest void b() {}"),
                    module("manimals-modules", "src/main/kotlin/C.kt", "class C"),
                    module("manimals-testkit", "src/main/kotlin/D.kt", "class D"),
                ),
            )

        assertEquals(2, problems.size, problems.toString())
        assertTrue(problems.any { it.startsWith("manimals-modules has no tests") })
        assertTrue(problems.any { it.startsWith("manimals-benchmarks is listed") })
    }
}
