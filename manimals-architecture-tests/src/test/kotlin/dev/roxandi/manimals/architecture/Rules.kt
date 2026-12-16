package dev.roxandi.manimals.architecture

import com.lemonappdev.konsist.api.container.KoScope

private const val ROOT = "dev.roxandi.manimals"

// Strings are consumed too, so that "//" inside one does not start a comment.
private val COMMENT_OR_STRING =
    Regex("""("{3}[\s\S]*?"{3}|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])+'|//[^\n]*|/\*[\s\S]*?\*/)""")
private val TEMPLATE = Regex("""\$\{([^}]*)}""")

/** A Kotlin or Java file with comments and string contents removed; `${...}` expressions are kept. */
class Source(
    val path: String,
    text: String,
) {
    val code =
        COMMENT_OR_STRING.replace(text) { match ->
            if (match.value.startsWith('/')) {
                " "
            } else {
                TEMPLATE.findAll(match.value).joinToString(" ", " ", " ") { it.groupValues[1] }
            }
        }
    val module = path.substringBefore('/')
    val isMain = "/src/main/" in path
    val packageName =
        Regex("""(?m)^\s*package\s+([\w.]+)""")
            .find(code)
            ?.groupValues
            ?.get(1)
            .orEmpty()
    val imports =
        Regex("""(?m)^\s*import\s+(?:static\s+)?([\w.]+)""")
            .findAll(code)
            .map { it.groupValues[1] }
            .toList()
}

private fun List<Source>.forbid(
    pattern: Regex,
    applies: (Source) -> Boolean = { true },
): List<String> =
    filter(applies).flatMap { source ->
        pattern.findAll(source.code).map { "${source.path}: ${it.value.trim()}" }.distinct()
    }

// Only the supertype list counts: taking a clock as a constructor parameter does not make a class a clock.
// Alternatives have disjoint prefixes; avoid a recursive regex frame per constructor character.
private const val PARENS = """\((?:[^()]++|\((?:[^()]++|\([^()]*\))*+\))*+\)"""
private const val SUPERTYPE = """(?:[\w.]+(?:<[^<>{}]*>)?(?:$PARENS)?\s*,\s*)*(?:[\w.]+\.)?"""

private fun Source.implements(type: String) =
    Regex(
        """\b(?:class|object)(?:\s+\w+)?(?:\s*<[^<>{}]*>)?(?:(?:\s+\w+)?\s+constructor)?(?:\s*$PARENS)?""" +
            """\s*:\s*$SUPERTYPE(?:$type)\b|\bimplements\s+$SUPERTYPE(?:$type)\b""",
    ).containsMatchIn(code)

private const val PLATFORM = """\b(org\.bukkit|io\.papermc|net\.kyori|com\.destroystokyo)\."""

// Rule 1.
fun engineWithoutPlatform(sources: List<Source>) = sources.forbid(Regex(PLATFORM)) { it.module == "manimals-engine" }

private val MODULE_IMPORTS =
    listOf("kotlin", "java", "javax", "org.jetbrains.annotations") +
        listOf("org.bukkit", "io.papermc", "com.destroystokyo", "net.kyori") +
        listOf("dev.roxandi.quill") +
        listOf("$ROOT.api", "$ROOT.engine", "$ROOT.modules")

// Rule 2.
fun modulesSeeOnlyApi(sources: List<Source>): List<String> {
    val main = sources.filter { it.module == "manimals-modules" && it.isMain }
    val imports =
        main.flatMap { source ->
            source.imports
                .filter { name -> MODULE_IMPORTS.none { name.startsWith("$it.") } }
                .map { "${source.path}: import $it" }
        }
    return imports + main.forbid(Regex("""\b$ROOT\.core\.[\w.]+"""))
}

// Rule 3. Files directly in the `modules` package (the module list) may see every module.
fun modulesDoNotSeeEachOther(sources: List<Source>): List<String> {
    val reference = Regex("""\b$ROOT\.modules\.([a-z]\w*)\.""")
    return sources.filter { it.module == "manimals-modules" }.flatMap { source ->
        val own = source.packageName.substringAfter("$ROOT.modules.", "").substringBefore('.')
        if (own.isEmpty()) {
            emptyList()
        } else {
            reference
                .findAll(source.code)
                .map { it.groupValues[1] }
                .filter { it != own && it != "shared" }
                .map { "${source.path}: $own uses $it" }
                .toList()
        }
    }
}

// Rule 4.
fun domainWithoutPlatform(sources: List<Source>) =
    sources.forbid(Regex(PLATFORM)) { "domain" in it.packageName.split('.') }

private val FOREIGN_APIS =
    mapOf(
        "kr.toxicity.model" to "manimals-adapter-bettermodel",
        "me.devnatan" to "manimals-adapter-inventory",
        "net.momirealms.craftengine" to "manimals-bridge-craftengine",
        "at.pcgamingfreaks" to "manimals-bridge-marriagemaster",
        "com.sk89q" to "manimals-bridge-worldguard",
        "me.clip.placeholderapi" to "manimals-bridge-placeholderapi",
        "io.github.miniplaceholders" to "manimals-bridge-miniplaceholders",
        "me.casperge.realisticseasons" to "manimals-bridge-realisticseasons",
        "net.momirealms.customcrops" to "manimals-bridge-customcrops",
        "dev.rosewood.roseloot" to "manimals-bridge-roseloot",
    )

// Rule 5.
fun foreignApisStayInTheirModule(sources: List<Source>) =
    FOREIGN_APIS.flatMap { (api, owner) ->
        sources.forbid(Regex("""\b${Regex.escape(api)}\.""")) { it.module != owner }
    }

// Rule 6.
fun noServerInternals(sources: List<Source>) =
    sources.forbid(Regex("""\b(org\.bukkit\.craftbukkit|net\.minecraft)\."""))

// Rule 7. Clock implementations may read real time; benchmarks may use nanoTime.
fun realTimeOnlyInClocks(sources: List<Source>): List<String> {
    val notClock = { source: Source -> !source.implements("GameClock|Clock") }
    return sources.forbid(
        Regex("""\b(System\s*(\.|::)\s*currentTimeMillis|(Instant|LocalDateTime)\s*(\.|::)\s*now)\b"""),
        notClock,
    ) +
        sources.forbid(Regex("""\bSystem\s*(\.|::)\s*nanoTime\b""")) {
            notClock(it) && it.module != "manimals-benchmarks"
        }
}

// Rule 8. `list.random()` and `shuffled()` without arguments use Random.Default as well.
fun randomnessOnlyInRandomSources(sources: List<Source>) =
    sources.forbid(
        Regex(
            """\bjava\.util\.(Random|concurrent\.ThreadLocalRandom)\b|\bThreadLocalRandom\b|\bMath\.random\b""" +
                """|\bRandom\.(Default\b|next\w+)|\bRandom\(\s*\)|\.(random|shuffled|shuffle)\(\s*\)""",
        ),
    ) { !it.implements("RandomSource") }

// Rule 9.
fun bukkitSchedulerOnlyInPaperScheduler(sources: List<Source>) =
    sources.forbid(
        Regex("""\bBukkit\.getScheduler\b|\bBukkitRunnable\b|\b(server|getServer\(\))\.(scheduler|getScheduler)\b"""),
    ) { !it.path.endsWith("/PaperScheduler.kt") } +
        sources.forbid(
            Regex("""\bworld\.(entities|getEntities|getEntitiesByClass)\b"""),
        ) { it.isMain && !it.path.endsWith("/PaperScheduler.kt") } +
        sources.forbid(
            Regex("""\b(getNearbyEntities|getNearbyPlayers)\s*\("""),
        ) { it.isMain && !it.path.endsWith("/RegionQueries.kt") } +
        sources.forbid(
            Regex(
                """\.(?:loadedChunks|getLoadedChunks|get(?:GlobalRegion|Region|Async)Scheduler)\b""" +
                    """|\.(?:globalRegion|region|async)Scheduler\b""" +
                    """|\.(?:scheduler|getScheduler\(\))\.(?:execute|run|runDelayed|runAtFixedRate)\b""",
            ),
        ) { it.isMain && !it.path.endsWith("/FoliaScheduler.kt") }

// Rule 10.
fun animalModulesAreRegisteredAndTested(sources: List<Source>): List<String> {
    val declarations =
        sources
            .filter { it.isMain }
            .flatMap { source -> supertypes(source, "AnimalModule").map { it to source } }
    val builtin = sources.filter { it.path.substringAfterLast('/').startsWith("BuiltinModules") }
    val tests =
        sources
            .filter { !it.isMain }
            .flatMap { Regex("""\bclass\s+(\w+)""").findAll(it.code) }
            .map { it.groupValues[1] }
            .toSet()
    return when {
        declarations.isEmpty() -> {
            emptyList()
        }

        builtin.isEmpty() -> {
            declarations.map { (name, source) -> "${source.path}: $name has no BuiltinModules" }
        }

        else -> {
            declarations.flatMap { (name, source) ->
                when {
                    builtin.none { Regex("""\b${Regex.escape(name)}\b""").containsMatchIn(it.code) } -> {
                        listOf("${source.path}: $name is not registered in BuiltinModules")
                    }

                    "${name}Test" !in tests -> {
                        listOf("${source.path}: $name has no ${name}Test")
                    }

                    else -> {
                        emptyList()
                    }
                }
            }
        }
    }
}

/** The names of the classes and objects of [source] whose header names [type]. */
private fun supertypes(
    source: Source,
    type: String,
): List<String> =
    Regex("""\b(?:class|object)\s+(\w+)""")
        .findAll(source.code)
        .mapNotNull { declaration ->
            val end = source.code.indexOf('{', declaration.range.last + 1)
            val header =
                if (end <
                    0
                ) {
                    source.code.substring(declaration.range.last + 1)
                } else {
                    source.code.substring(declaration.range.last + 1, end)
                }
            declaration.groupValues[1].takeIf { Regex("""\b${Regex.escape(type)}\b""").containsMatchIn(header) }
        }.toList()

// Rule 12.
fun publicApiHasKDoc(api: KoScope): List<String> {
    val classes = api.classes().filter { it.hasPublicOrDefaultModifier && !it.hasKDoc }.map { it.location }
    val interfaces = api.interfaces().filter { it.hasPublicOrDefaultModifier && !it.hasKDoc }.map { it.location }
    val objects =
        api
            .objects()
            .filter { it.hasPublicOrDefaultModifier && !it.hasCompanionModifier && !it.hasKDoc }
            .map { it.location }
    return classes + interfaces + objects
}

private val MUTABLE_HOLDER =
    Regex(
        """\bmutable\w*Of\b|\bMutable\w+|\b\w*(HashMap|HashSet|ArrayList|ArrayDeque|ConcurrentLinked\w+|Atomic\w+)\b""",
    )

// Rule 13. The plugin entry point is the only place allowed to keep global state.
fun noStatefulSingletons(scope: KoScope): List<String> =
    scope
        .objects()
        .filterNot { it.path.endsWith("MAnimalsPlugin.kt") }
        .filter { singleton ->
            singleton
                .properties(includeNested = false)
                .any { it.isVar || MUTABLE_HOLDER.containsMatchIn(it.text) }
        }.map { it.location }
