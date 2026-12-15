package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType

private const val CATEGORY = "cosmetics/"
private const val VEC = 3

/**
 * Compiles the files of `cosmetics/` (R-COS-01, R-COS-03, R-COS-04). A cosmetic with no render for any species is the
 * error MA-COS-001 and is left out. The bones and parts of a model are checked later, when a cosmetic is put on.
 */
internal fun compileCosmetics(
    trees: Map<String, MapNode>,
    diagnostics: MutableList<Diagnostic>,
): Map<String, Cosmetic> {
    val result = LinkedHashMap<String, Cosmetic>()
    trees.filterKeys { it.startsWith(CATEGORY) }.forEach { (key, tree) ->
        val id = key.removePrefix(CATEGORY)
        val render = tree["render"] as? MapNode
        val species = renders(render?.get("species"))
        val templates = renders(render?.get("templates"))
        val hasDefault = render?.entries?.containsKey("default") == true
        val default = render?.get("default")?.let(::renderOf)
        val usable = species.values.any { it != null } || templates.values.any { it != null } || default != null
        val slot = text(tree["slot"])
        if (!usable || slot == null) {
            val why = if (slot == null) "has no slot" else "has no render for any species"
            diagnostics += Diagnostic(DiagnosticCode.NO_RENDER, "the cosmetic $id $why", tree.pos)
            return@forEach
        }
        result[id] =
            Cosmetic(
                id = id,
                items = items(tree["items"]),
                slot = slot,
                species = species,
                templates = templates,
                hasDefault = hasDefault,
                default = default,
                tint = tint(tree["variants"]),
                hides = texts(tree["hides"]),
                enables = texts(tree["enables"]),
                conflicts = texts(tree["conflicts"]),
                requiresStage = text((tree["requires"] as? MapNode)?.get("stage")),
            )
    }
    return result
}

private fun text(node: RawNode?): String? = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value

private fun texts(node: RawNode?): List<String> = (node as? ListNode)?.items.orEmpty().mapNotNull(::text)

private fun number(node: RawNode?): Double? = text(node)?.toDoubleOrNull()

private fun items(node: RawNode?): Map<String, String?> =
    when (node) {
        is ListNode -> node.items.mapNotNull(::text).associateWith { null }
        is MapNode -> node.entries.mapValues { (_, entry) -> text((entry.value as? MapNode)?.get("variant")) }
        else -> emptyMap()
    }

private fun tint(node: RawNode?): Map<String, List<String>> =
    (node as? MapNode)
        ?.entries
        .orEmpty()
        .mapNotNull { (name, entry) ->
            texts((entry.value as? MapNode)?.get("tint")).takeIf { it.isNotEmpty() }?.let { name to it }
        }.toMap()

// A key with `~` is a render that is null: the cosmetic cannot be worn there.
internal fun renders(node: RawNode?): Map<String, CosmeticRender?> =
    (node as? MapNode)?.entries.orEmpty().mapValues { (_, entry) -> renderOf(entry.value) }

private fun renderOf(node: RawNode): CosmeticRender? {
    val map = node as? MapNode ?: return null
    val mode = text(map["mode"])
    return when (mode) {
        "part" -> {
            text(map["part"])?.let(CosmeticRender::Part)
        }

        "attach" -> {
            text(map["model"])?.let {
                CosmeticRender.Attach(it, text(map["bone"]), fit(map["fit"]), text(map["size_from_bone"]) == "true")
            }
        }

        "composite" -> {
            CosmeticRender.Composite((map["pieces"] as? ListNode)?.items.orEmpty().mapNotNull(::renderOf))
        }

        else -> {
            null
        }
    }
}

private fun fit(node: RawNode?): ModelTransform {
    val map = node as? MapNode ?: return ModelTransform()
    return ModelTransform(vec(map["offset"]), vec(map["rotation"]), number(map["scale"]) ?: 1.0)
}

private fun vec(node: RawNode?): Vec3 {
    val values = (node as? ListNode)?.items.orEmpty().map { number(it) ?: 0.0 }
    return if (values.size == VEC) Vec3(values[0], values[1], values[2]) else Vec3.ZERO
}
