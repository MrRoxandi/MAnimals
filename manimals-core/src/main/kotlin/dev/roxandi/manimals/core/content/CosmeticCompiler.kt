package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticEffects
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
import dev.roxandi.quill.core.SourcePos
import java.io.IOException

private const val CATEGORY = "cosmetics/"
private const val VEC = 3

internal fun loadCosmetics(
    trees: Map<String, MapNode>,
    diagnostics: MutableList<Diagnostic>,
    tuning: CosmeticTuning?,
): Map<String, Cosmetic> {
    val pos = SourcePos("data/cosmetic-fits.properties", 1, 1)
    return try {
        compileCosmetics(trees, diagnostics, tuning)
    } catch (e: IOException) {
        diagnostics += Diagnostic(DiagnosticCode.YAML_SYNTAX, e.toString(), pos)
        emptyMap()
    } catch (e: IllegalArgumentException) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, e.toString(), pos)
        emptyMap()
    }
}

/**
 * Compiles the files of `cosmetics/` (R-COS-01, R-COS-03, R-COS-04). A cosmetic with no render for any species is the
 * error MA-COS-001 and is left out. The bones and parts of a model are checked later, when a cosmetic is put on.
 */
internal fun compileCosmetics(
    trees: Map<String, MapNode>,
    diagnostics: MutableList<Diagnostic>,
    tuning: CosmeticTuning? = null,
): Map<String, Cosmetic> {
    val result = LinkedHashMap<String, Cosmetic>()
    val fits = tuning?.read().orEmpty()
    trees.filterKeys { it.startsWith(CATEGORY) }.forEach { (key, tree) ->
        val id = key.removePrefix(CATEGORY)
        val render = tree["render"] as? MapNode
        val species = renders(render?.get("species"))
        val templates = renders(render?.get("templates"))
        val hasDefault = render?.entries?.containsKey("default") == true
        val default = render?.get("default")?.let(::renderOf)
        val usable = species.values.any { it != null } || templates.values.any { it != null } || default != null
        val slot = text(tree["slot"])
        if ((species.values + templates.values + default).any { it?.hasRotation() == true }) {
            diagnostics +=
                Diagnostic(DiagnosticCode.INVALID_BONE, "rotate $id in the model instead of fit.rotation", tree.pos)
        }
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
                effects = effects(tree, fits[id].orEmpty()),
            )
    }
    return result
}

private fun effects(
    tree: MapNode,
    tuned: Map<String, ModelTransform>,
): CosmeticEffects {
    fun mapping(key: String) = (tree[key] as? MapNode)?.entries.orEmpty()

    fun strings(key: String) = mapping(key).mapNotNull { (k, v) -> text(v.value)?.let { k to it } }.toMap()
    return CosmeticEffects(
        armor = number((tree["stats"] as? MapNode)?.get("armor"))?.takeIf { it.isFinite() && it >= 0 } ?: 0.0,
        sounds = strings("sounds"),
        animations = strings("animations"),
        models =
            mapping("variants")
                .mapNotNull { (k, v) ->
                    val variant = v.value as? MapNode
                    text(variant?.get("model") ?: variant?.get("texture"))?.let { k to it }
                }.toMap(),
        fits =
            mapping("fits").mapValues { fit(it.value.value) } +
                listOfNotNull(tree["fit"]?.let { "default" to fit(it) }).toMap() + tuned,
    )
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
    fun vec(value: RawNode?): Vec3 {
        val values = (value as? ListNode)?.items.orEmpty().map { number(it) ?: 0.0 }
        return if (values.size == VEC) Vec3(values[0], values[1], values[2]) else Vec3.ZERO
    }

    val map = node as? MapNode ?: return ModelTransform()
    return ModelTransform(vec(map["offset"]), vec(map["rotation"]), number(map["scale"]) ?: 1.0)
}
