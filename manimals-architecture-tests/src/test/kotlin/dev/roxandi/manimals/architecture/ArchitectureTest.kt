package dev.roxandi.manimals.architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.container.KoScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ArchitectureTest {
    private val root = File("..").canonicalFile
    private val sources =
        root
            .listFiles()
            .orEmpty()
            .filter { it.name.startsWith("manimals-") }
            .flatMap {
                it
                    .resolve("src")
                    .listFiles()
                    .orEmpty()
                    .toList()
            }.flatMap { listOf(it.resolve("kotlin"), it.resolve("java")) }
            .flatMap { it.walk().toList() }
            .filter { it.extension == "kt" || it.extension == "java" }
            .map { Source(it.relativeTo(root).invariantSeparatorsPath, it.readText()) }

    private fun production(): KoScope = Konsist.scopeFromProduction()

    private fun assertNone(violations: List<String>) = assertEquals("", violations.joinToString("\n"))

    @Test
    fun `sources of every module are scanned`() {
        assertTrue(sources.any { it.module == "manimals-engine" })
        assertTrue(sources.any { it.path.endsWith("MAnimalsLoader.java") })
        assertTrue(production().files.any { it.path.endsWith("MAnimalsPlugin.kt") })
    }

    @Test
    fun `engine does not know Bukkit, Paper or Adventure`() = assertNone(engineWithoutPlatform(sources))

    @Test
    fun `built-in modules see only the API and engine`() = assertNone(modulesSeeOnlyApi(sources))

    @Test
    fun `built-in modules do not use each other`() = assertNone(modulesDoNotSeeEachOther(sources))

    @Test
    fun `domain packages do not know the platform`() = assertNone(domainWithoutPlatform(sources))

    @Test
    fun `third party plugin APIs stay in their module`() = assertNone(foreignApisStayInTheirModule(sources))

    @Test
    fun `no NMS or CraftBukkit`() = assertNone(noServerInternals(sources))

    @Test
    fun `real time is read only by clocks`() = assertNone(realTimeOnlyInClocks(sources))

    @Test
    fun `randomness comes only from RandomSource`() = assertNone(randomnessOnlyInRandomSources(sources))

    @Test
    fun `the Bukkit scheduler is used only by PaperScheduler`() =
        assertNone(bukkitSchedulerOnlyInPaperScheduler(sources))

    @Test
    fun `built-in modules are registered and tested`() = assertNone(animalModulesAreRegisteredAndTested(sources))

    // Rule 11. Checked against the page for server owners: the internal reference is not in the repository.
    @Test
    fun `every mechanic is documented`() {
        val page = root.resolve("docs/features/behavior.md").readText()
        val mechanics =
            root
                .resolve("manimals-core/src/main")
                .walk()
                .filter { it.extension == "kt" }
                .flatMap { Regex("""Mechanic\("(\w+)"""").findAll(it.readText()) }
                .map { it.groupValues[1] }
                .toList()
        assertTrue("signal" in mechanics)
        assertNone(mechanics.filter { "`$it`" !in page })
    }

    @Test
    fun `public API types have KDoc`() =
        assertNone(publicApiHasKDoc(production().slice { "/manimals-api/" in it.path.replace('\\', '/') }))

    @Test
    fun `no singletons with mutable state`() = assertNone(noStatefulSingletons(production()))
}
