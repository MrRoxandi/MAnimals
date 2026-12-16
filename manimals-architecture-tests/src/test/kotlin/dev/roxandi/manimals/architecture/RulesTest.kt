package dev.roxandi.manimals.architecture

import com.lemonappdev.konsist.api.Konsist
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The modules are still almost empty, so every rule is also shown to catch a violation. */
class RulesTest {
    private fun source(
        path: String,
        code: String,
    ) = listOf(Source(path, code))

    private fun engine(code: String) = source("manimals-engine/src/main/kotlin/A.kt", code)

    private fun module(code: String) =
        source(
            "manimals-modules/src/main/kotlin/A.kt",
            "package dev.roxandi.manimals.modules.needs\n$code",
        )

    private fun assertCount(
        expected: Int,
        violations: List<String>,
    ) = assertEquals(expected, violations.size, violations.toString())

    @Test
    fun `comments and strings are ignored but templates are not`() {
        val ignored =
            """
            // org.bukkit.A
            /* net.kyori.B */
            val a = "io.papermc.C // x"
            """.trimIndent()
        assertCount(0, engineWithoutPlatform(engine(ignored)))
        // An escaped quote does not end a string, and a quote character does not start one.
        assertCount(0, engineWithoutPlatform(engine("""val a = "\" org.bukkit.A" """)))
        assertCount(1, engineWithoutPlatform(engine("""val q = '"'; val b = org.bukkit.B; val c = '\''""")))
        assertCount(1, realTimeOnlyInClocks(engine("""val a = "at ${'$'}{System.currentTimeMillis()}" """)))
    }

    @Test
    fun `engine rule catches imports and qualified names`() {
        assertCount(2, engineWithoutPlatform(engine("import org.bukkit.Bukkit\nval a = net.kyori.adventure.A")))
    }

    @Test
    fun `module rules catch core, foreign libraries and other modules`() {
        val code =
            """
            import dev.roxandi.manimals.api.A
            import dev.roxandi.manimals.core.B
            import dev.roxandi.manimals.modules.genetics.C
            import dev.roxandi.manimals.modules.shared.D
            import dev.roxandi.manimals.modules.needs.domain.E
            """.trimIndent()
        assertCount(2, modulesSeeOnlyApi(module(code)))
        assertCount(1, modulesDoNotSeeEachOther(module(code)))
    }

    @Test
    fun `domain, foreign API and internals rules`() {
        val domain = source("manimals-modules/src/main/kotlin/A.kt", "package a.domain\nimport org.bukkit.World")
        assertCount(1, domainWithoutPlatform(domain))
        assertCount(1, foreignApisStayInTheirModule(engine("import kr.toxicity.model.api.BetterModel")))
        assertCount(
            0,
            foreignApisStayInTheirModule(
                source("manimals-adapter-bettermodel/src/main/kotlin/A.kt", "import kr.toxicity.model.api.BetterModel"),
            ),
        )
        assertCount(1, noServerInternals(engine("import net.minecraft.world.entity.Entity")))
    }

    @Test
    fun `time rule allows clock implementations only`() {
        val calls = "val a = System.currentTimeMillis() + System.nanoTime(); val b = Instant.now()"
        assertCount(3, realTimeOnlyInClocks(engine(calls)))
        assertCount(0, realTimeOnlyInClocks(engine("class SystemClock : GameClock { $calls }")))
        assertCount(0, realTimeOnlyInClocks(source("manimals-benchmarks/src/main/kotlin/A.kt", "System.nanoTime()")))
    }

    @Test
    fun `randomness rule allows RandomSource implementations only`() {
        val calls = "val a = Math.random(); val b = Random.nextInt(); val c = list.random()"
        assertCount(3, randomnessOnlyInRandomSources(engine(calls)))
        assertCount(0, randomnessOnlyInRandomSources(engine("class Seeded(seed: Long) : RandomSource { $calls }")))
        assertCount(0, randomnessOnlyInRandomSources(engine("val r = Random(42)")))
        assertCount(3, randomnessOnlyInRandomSources(engine("class Genes(private val r: RandomSource) { $calls }")))
        assertCount(
            0,
            randomnessOnlyInRandomSources(engine("class S(x: Int = of(1)) : Base(x), RandomSource { $calls }")),
        )
    }

    @Test
    fun `region schedulers and startup scans stay behind their platform boundary`() {
        val code = "s.regionScheduler; body.scheduler.execute(); Bukkit.getAsyncScheduler(); s.globalRegionScheduler"
        assertCount(4, bukkitSchedulerOnlyInPaperScheduler(engine(code)))
        val folia = source("manimals-core/src/main/kotlin/FoliaScheduler.kt", code)
        assertCount(0, bukkitSchedulerOnlyInPaperScheduler(folia))
        assertCount(2, bukkitSchedulerOnlyInPaperScheduler(engine("world.entities; world.getEntitiesByClass(Item)")))
        assertCount(1, bukkitSchedulerOnlyInPaperScheduler(engine("world.loadedChunks")))
        val nearby = "body.getNearbyEntities(8, 8, 8); world.getNearbyPlayers(location, radius)"
        assertCount(2, bukkitSchedulerOnlyInPaperScheduler(engine(nearby)))
        assertCount(0, bukkitSchedulerOnlyInPaperScheduler(source("manimals-core/src/main/RegionQueries.kt", nearby)))
    }

    @Test
    fun `scheduler rule allows PaperScheduler only`() {
        val code = "val a = Bukkit.getScheduler(); val b = plugin.server.scheduler; class T : BukkitRunnable()"
        assertCount(3, bukkitSchedulerOnlyInPaperScheduler(engine(code)))
        assertCount(
            0,
            bukkitSchedulerOnlyInPaperScheduler(source("manimals-core/src/main/kotlin/PaperScheduler.kt", code)),
        )
    }

    @Test
    fun `module registration rule needs BuiltinModules and a test`() {
        val implementation =
            source(
                "manimals-modules/src/main/kotlin/NeedsModule.kt",
                "package a\nclass NeedsModule : AnimalModule { }",
            )
        assertCount(0, animalModulesAreRegisteredAndTested(engine("class NotAModule")))
        assertCount(1, animalModulesAreRegisteredAndTested(implementation))

        val builtin =
            source(
                "manimals-modules/src/main/kotlin/BuiltinModules.kt",
                "val all = listOf(NeedsModule)",
            )
        assertCount(1, animalModulesAreRegisteredAndTested(implementation + builtin))

        val test = source("manimals-modules/src/test/kotlin/NeedsModuleTest.kt", "class NeedsModuleTest")
        assertCount(0, animalModulesAreRegisteredAndTested(implementation + builtin + test))
    }

    @Test
    fun `KDoc and singleton rules on fixtures`() {
        val fixtures = Konsist.scopeFromDirectory("manimals-architecture-tests/src/test/resources/fixtures")

        assertCount(3, publicApiHasKDoc(fixtures))
        assertCount(2, noStatefulSingletons(fixtures))
    }
}
