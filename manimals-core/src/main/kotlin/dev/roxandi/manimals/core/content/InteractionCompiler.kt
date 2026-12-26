package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.InteractionDefinition
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import org.bukkit.Material

private val fields = setOf("profile", "gesture", "item", "action", "permission", "zone", "cooldown_ticks", "emote")
private val actions = setOf("pet", "feed", "brush", "carry", "leash", "inspect")
private val token = Regex("[a-z0-9_./:-]+")

internal class InteractionCompiler(
    private val items: ItemProviders,
    private val profiles: Map<String, AnimalProfile>,
    private val diagnostics: MutableList<Diagnostic>,
) {
    @Suppress("ReturnCount")
    fun compile(settings: MapNode?): List<InteractionDefinition> {
        val routes = (settings?.get("rp") as? MapNode)?.get("interactions") ?: return emptyList()
        if (routes !is ListNode) {
            invalid(routes, "expected a list")
            return emptyList()
        }
        val seen = mutableSetOf<Triple<String, String, ItemRef>>()
        val result =
            routes.items.mapNotNull { node ->
                val route = parse(node) ?: return@mapNotNull null
                if (!seen.add(Triple(route.profile, route.gesture, route.item))) invalid(node, "ambiguous click")
                route
            }
        return java.util.List.copyOf(result)
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun parse(node: RawNode): InteractionDefinition? {
        if (node !is MapNode) return invalid(node, "expected a mapping")
        for ((key, entry) in node.entries) {
            val value = (entry.value as? ScalarNode)?.value
            if (key !in fields || value == null || !token.matches(value)) return invalid(entry.value, "invalid $key")
        }

        fun text(key: String) = (node[key] as? ScalarNode)?.value
        val profile = text("profile")?.takeIf(profiles::containsKey) ?: return invalid(node, "unknown profile")
        val gesture =
            text("gesture")?.takeIf { it == "click" || it == "sneak" } ?: return invalid(node, "invalid gesture")
        val item = text("item")?.let(ItemRef::parse)?.takeIf(::known) ?: return invalid(node, "unknown item")
        val action = text("action")?.takeIf(actions::contains) ?: return invalid(node, "unknown action")
        val ticks = text("cooldown_ticks")?.toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
        if (node["cooldown_ticks"] != null && ticks == null) return invalid(node, "invalid cooldown_ticks")
        return InteractionDefinition(
            profile,
            gesture,
            item,
            action,
            text("permission"),
            text("zone"),
            ticks,
            text("emote") ?: "rp.$action",
        )
    }

    private fun known(item: ItemRef): Boolean =
        if (item.provider == "minecraft") {
            Material.getMaterial(item.id.uppercase())?.let { it != Material.AIR } == true
        } else {
            items.get(item.provider) != null
        }

    private fun invalid(
        node: RawNode,
        message: String,
    ): Nothing? {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "rp.interactions: $message", node.pos)
        return null
    }
}
