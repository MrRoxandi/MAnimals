package dev.roxandi.manimals.core.card

import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode

/** Reads the `card` section of `config.yml`; a wrong value keeps its default and is reported. */
public fun cardSettings(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): CardSettings {
    val section = settings?.get("card") as? MapNode ?: return CardSettings()
    val defaults = CardSettings()

    fun flag(
        key: String,
        default: Boolean,
    ): Boolean {
        val node = section[key]
        val value = (node as? ScalarNode)?.value?.lowercase()
        if (node != null && value != "true" && value != "false") {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "card.$key is true or false", node.pos)
        }
        return if (value == "true" || value == "false") value == "true" else default
    }

    fun radius(): Double {
        val node = section["tag_radius"]
        val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        if (node != null && value == null) {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "card.tag_radius is a distance in blocks", node.pos)
        }
        return value ?: defaults.tagRadius
    }

    return CardSettings(
        gui = flag("gui", defaults.gui),
        tags = flag("tags", defaults.tags),
        tagRadius = radius(),
        chat = flag("chat", defaults.chat),
    )
}
