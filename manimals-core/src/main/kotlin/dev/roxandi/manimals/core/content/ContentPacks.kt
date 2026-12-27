package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.quill.core.Code
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.PackPatch
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.YamlLoader
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

private enum class PackWarning(
    override val id: String,
) : Code {
    REQUIREMENT("MA-CFG-040"),
    PATCH("MA-CFG-041"),
    ;

    override val severity = Severity.WARNING
}

internal data class PackInfo(
    val id: String,
    val version: String,
    val authors: List<String>,
    val priority: Int,
    val enabled: Boolean,
    val missing: String? = null,
    val strict: Boolean = false,
)

private class Pack(
    val info: PackInfo,
    val plugins: Map<String, String>,
    val dependencies: Map<String, String>,
    val assets: Map<String, String>,
    val entries: Map<String, ByteArray>,
)

private fun invalid(message: String): Nothing = throw IOException(message)

private fun RawNode?.text(): String = (this as? ScalarNode)?.value ?: invalid("expected a scalar in pack.yml")

private fun RawNode?.fields(): Map<String, RawNode> =
    when (this) {
        null -> emptyMap()
        is MapNode -> entries.mapValues { it.value.value }
        else -> invalid("expected a mapping in pack.yml")
    }

private fun manifest(
    id: String,
    enabled: Boolean,
    entries: Map<String, ByteArray>,
    diagnostics: MutableList<Diagnostic>,
): Pack {
    val text = entries["pack.yml"]?.decodeToString() ?: invalid("missing packs/$id/pack.yml")
    val loaded = YamlLoader.load("packs/$id/pack.yml", text)
    diagnostics += loaded.diagnostics
    val root = loaded.root.fields()
    if (root["id"].text() != id) invalid("pack.yml id must match $id")
    val version = root["version"].text()
    if (!safeName(version)) invalid("invalid version of $id")
    val authors =
        root["authors"]
            ?.let { node ->
                (node as? ListNode)?.items?.map { it.text() } ?: invalid("authors of $id must be a list")
            }.orEmpty()
    val priority = root["priority"]?.let { it.text().toIntOrNull() ?: invalid("invalid priority of $id") } ?: 0
    val requires = root["requires"].fields()
    val plugins = (requires - "packs").mapKeys { it.key.lowercase() }.mapValues { it.value.text() }
    val strict = strictWords(root["strict"], plugins["manimals"], diagnostics)
    val assets = root["assets"].fields().mapValues { it.value.text().removeSuffix("/") }
    if (assets.any { (key, path) -> key !in setOf("bettermodel", "craftengine") || !safePath(path) }) {
        invalid("invalid assets of $id")
    }
    return Pack(
        PackInfo(id, version, authors, priority, enabled, strict = strict),
        plugins,
        requires["packs"].fields().mapValues { it.value.text() },
        assets,
        entries,
    )
}

private val constraint = Regex("""(>=|<=|>|<|=)?(\d+(?:\.\d+)*)""")

private fun strictWords(
    flag: RawNode?,
    requirement: String?,
    diagnostics: MutableList<Diagnostic>,
): Boolean {
    if (flag != null && (flag !is ScalarNode || flag.type != ScalarType.BOOL)) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "strict must be true or false", flag.pos)
    }
    val minimum = requirement?.removePrefix(">")?.removePrefix("=")
    return (flag as? ScalarNode)?.value == "true" || (minimum != null && matches(minimum, ">=0.3.0"))
}

@Suppress("ReturnCount")
private fun matches(
    actual: String?,
    wanted: String,
): Boolean {
    if (actual == null) return false
    if (wanted == "*" || wanted == actual) return true
    val (operator, version) = constraint.matchEntire(wanted)?.destructured ?: return false
    val left =
        actual
            .removePrefix("v")
            .substringBefore('-')
            .substringBefore('+')
            .split('.')
    val right = version.split('.')
    var order = 0
    for (index in 0 until maxOf(left.size, right.size)) {
        val a = left.getOrElse(index) { "0" }.toIntOrNull() ?: return false
        val b = right.getOrElse(index) { "0" }.toIntOrNull() ?: return false
        if (order == 0) order = a.compareTo(b)
    }
    return when (operator) {
        ">=" -> order >= 0
        "<=" -> order <= 0
        ">" -> order > 0
        "<" -> order < 0
        else -> order == 0
    }
}

private fun missing(
    required: Map<String, String>,
    available: Map<String, String>,
): String? =
    required.entries.firstOrNull { (name, version) -> !matches(available[name], version) }?.let {
        "${it.key} ${it.value}"
    }

internal class ContentPacks(
    private val root: Path?,
    private val change: Pair<String, Boolean>?,
    private val diagnostics: MutableList<Diagnostic>,
) {
    val info = linkedMapOf<String, PackInfo>()

    fun checkWords() {
        diagnostics.replaceAll { issue ->
            val pack =
                issue.pos.file
                    .takeIf { it.startsWith("packs/") }
                    ?.split('/')
                    ?.get(1)
            if (issue.code == DiagnosticCode.RESERVED_WORD && info[pack]?.strict == true) {
                val hint = "use a supported word from /ma docs export"
                Diagnostic(DiagnosticCode.UNKNOWN_ACTION, issue.message, issue.pos, hint)
            } else {
                issue
            }
        }
    }

    val files = mutableListOf<ContentFile>()
    private val assets = mutableListOf<PackAsset>()
    private val models = mutableMapOf<String, String>()
    private var installModels = false
    private val patches = mutableListOf<PackPatch>()

    private fun validName(id: String) = safeName(id) && id == id.lowercase() && id !in setOf("manimals", ".disabled")

    fun read(plugins: () -> Map<String, String>) {
        if (root == null || Files.notExists(root, NOFOLLOW_LINKS)) {
            if (change != null) invalid("missing packs directory")
            return
        }
        val reader = PackFiles()
        val packs = linkedMapOf<String, Pack>()
        for (source in packSources(root)) {
            val name = source.fileName.toString()
            val id = if (Files.isDirectory(source, NOFOLLOW_LINKS)) name else name.removeSuffix(".zip")
            if (!validName(id) || id in packs) {
                invalid("invalid or duplicate pack id: $id")
            }
            val enabled = if (change?.first == id) change.second else !disabled(root, id)
            packs[id] = manifest(id, enabled, reader.read(source), diagnostics)
        }
        if (change != null && change.first !in packs) invalid("unknown pack ${change.first}")
        if (packs.isNotEmpty()) resolve(packs.values.sortedBy { it.info.id }, plugins().mapKeys { it.key.lowercase() })
        val pluginsFolder = root.toAbsolutePath().parent.parent
        if (installModels && models.isNotEmpty()) checkInstalledModels(pluginsFolder.resolve("BetterModel"))
    }

    private fun checkInstalledModels(plugin: Path) {
        val folder = plugin.resolve("models")
        if (!Files.isDirectory(plugin, NOFOLLOW_LINKS) || !Files.isDirectory(folder, NOFOLLOW_LINKS)) return
        Files.walk(folder).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".bbmodel", ignoreCase = true) }.forEach { file ->
                val target = models[file.fileName.toString().lowercase()]
                if (target != null && file != folder.resolve(target)) invalid("duplicate model name: $target, $file")
            }
        }
    }

    private fun resolve(
        packs: List<Pack>,
        plugins: Map<String, String>,
    ) {
        installModels = "bettermodel" in plugins
        val active = mutableMapOf<String, String>()

        fun reason(pack: Pack) = missing(pack.plugins, plugins) ?: missing(pack.dependencies, active)

        // Only a pack with all prerequisites already active can join; cycles stay pending.
        do {
            val before = active.size
            for (pack in packs) {
                if (pack.info.enabled && pack.info.id !in active && reason(pack) == null) {
                    active[pack.info.id] = pack.info.version
                }
            }
        } while (active.size > before)
        for (pack in packs) {
            val id = pack.info.id
            val missing = if (pack.info.enabled) reason(pack) else null
            info[id] = pack.info.copy(missing = missing)
            if (missing != null) {
                val pos = SourcePos("packs/$id/pack.yml", 1, 1)
                diagnostics += Diagnostic(PackWarning.REQUIREMENT, "$id requires $missing", pos)
            } else if (pack.info.enabled) {
                collect(pack)
            }
        }
    }

    private fun collect(pack: Pack) {
        val id = pack.info.id
        for ((path, bytes) in pack.entries) {
            val category = path.substringBefore('/')
            val local = path.substringAfter('/').removeSuffix(".yml")
            when {
                path == "curves.yml" -> {
                    files += ContentFile("", "$id:curves", bytes.decodeToString(), FileOrigin.PACK)
                }

                path.endsWith(".yml") && category in CONTENT_CATEGORIES -> {
                    files += ContentFile(category, "$id:$local", bytes.decodeToString(), FileOrigin.PACK)
                }

                category == "patches" && path.endsWith(".yml") -> {
                    val loaded = YamlLoader.load("packs/$id/$path", bytes.decodeToString())
                    diagnostics += loaded.diagnostics
                    val tree = loaded.root as? MapNode ?: invalid("expected a map in $path")
                    patches += PackPatch(id, pack.info.priority, path.substringAfter('/'), tree)
                }
            }
            collectAssets(pack, path, bytes)
        }
    }

    private fun collectAssets(
        pack: Pack,
        path: String,
        bytes: ByteArray,
    ) {
        val id = pack.info.id
        for ((plugin, folder) in pack.assets) {
            if (!path.startsWith("$folder/")) continue
            val relative = path.removePrefix("$folder/")
            when {
                plugin == "bettermodel" && relative.endsWith(".bbmodel", ignoreCase = true) -> {
                    val name = relative.substringAfterLast('/')
                    val previous = models.putIfAbsent(name.lowercase(), "$id/$relative")
                    if (previous != null) invalid("duplicate model name: $previous, $id/$relative")
                    if (name != name.lowercase() || name == ".bbmodel") invalid("invalid model name: $name")
                    if (installModels) assets += PackAsset("BetterModel/models/$id/$relative", bytes)
                }

                plugin == "craftengine" && relative.endsWith(".yml") -> {
                    assets += PackAsset("CraftEngine/resources/$id/configuration/$relative", bytes)
                }
            }
        }
    }

    fun targeted(files: Map<String, ContentFile>): List<PackPatch> =
        patches.mapNotNull { patch ->
            val parts = patch.path.removeSuffix(".yml").split('/', limit = PATCH_PARTS)
            if (parts.size != PATCH_PARTS) invalid("expected patches/<pack>/<category>/<file>.yml")
            val (owner, category, local) = parts
            val id = if (owner == "manimals") local else "$owner:$local"
            val target = files["$category/$id"]
            if (target == null || target.origin == FileOrigin.SERVER || owner == patch.pack) {
                diagnostics += Diagnostic(PackWarning.PATCH, "cannot patch ${patch.path}", patch.root.pos)
                return@mapNotNull null
            }
            if (patch.root.entries.keys
                    .any { it.trimEnd('!', '+', '-') in setOf("id", "extends", "abstract") }
            ) {
                val message = "cannot patch id, extends or abstract"
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, patch.root.pos)
                return@mapNotNull null
            }
            // Quill resolves the whole inheritance chain under one category. Keep its leaf distinct
            // even if a template and a species have the same file name.
            val prefix = if (owner == "manimals") "" else "$owner/"
            val path = if (category == "species") "templates/$leaf$local.yml" else "$category/$local.yml"
            if (prefix.isEmpty() && path.substringBefore('/') in info && path.count { it == '/' } > 1) {
                invalid("ambiguous patch path ${patch.path}: pack name matches a category")
            }
            val tree = if (category == "templates" || category == "species") migrateSpecies(patch.root) else patch.root
            patch.copy(path = prefix + path, root = tree)
        }

    var leaf = "species/"
        private set

    fun avoidCollisions(files: Collection<ContentFile>) {
        while (files.any { it.id.substringAfter(':').startsWith(leaf) }) leaf = "_$leaf"
    }

    fun install() {
        if (root == null) return
        assets.forEach { it.install(root.toAbsolutePath().parent.parent) }
        change?.let { (id, enabled) -> setEnabled(root, id, enabled) }
    }
}
