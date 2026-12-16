package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.AnimationLayer
import dev.roxandi.manimals.api.AnimationProfile
import dev.roxandi.manimals.api.ClipMarker
import dev.roxandi.manimals.api.Transition
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.LayerStack
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.SchemaRegistry
import org.bukkit.Particle

internal fun SchemaRegistry.registerProfiles() {
    schema("animations") {
        key("id", text())
        key("extends", text())
        key("contexts", map(map(text())))
        key("idle_variants", list(text()))
        key("speeds", map(decimal()))
        key(
            "transitions",
            map(
                section {
                    key("animation", text())
                    key("duration", duration())
                    key("blend", duration())
                    key("blend_in", duration())
                    key("blend_out", duration())
                    key("interrupt", bool())
                    key("sync", bool())
                },
            ),
        )
        key(
            "layers",
            map(
                section {
                    key("clip", text(), required = true)
                    key("bones", list(text()), required = true)
                    key("enabled_in", list(text()))
                    key("priority", int())
                    key("interval", duration())
                },
            ),
        )
        key(
            "markers",
            map(
                map(
                    section {
                        key("event", text(), required = true)
                        key("sound", text())
                        key("particle", text())
                    },
                ),
            ),
        )
    }
}

internal fun compileProfiles(
    files: Map<String, MapNode>,
    diagnostics: MutableList<Diagnostic>,
): Map<String, AnimationProfile> {
    val reader = ProfileReader(diagnostics)
    val profiles = files.filterKeys { it.startsWith("animations/") }.mapKeys { it.key.substringAfter('/') }
    return profiles.mapValues { (id, node) ->
        val chain = linkedMapOf(id to node)
        var parent = node.text("extends")?.let { profileId(id, it, profiles) }
        while (parent != null) {
            val base = files["animations/$parent"]
            if (base == null || parent in chain) {
                diagnostics.wrong(node, "unknown or recursive animation profile $parent")
                break
            }
            chain[parent] = base
            val owner = parent
            parent = base.text("extends")?.let { profileId(owner, it, profiles) }
        }
        val sink = DiagnosticSink()
        val tree = LayerStack.merge(chain.values.reversed(), sink, GAME_VALUES)
        diagnostics += sink.diagnostics
        reader.read(tree)
    }
}

internal fun profileId(
    owner: String,
    name: String,
    profiles: Map<String, *>,
): String {
    val local = "${owner.substringBefore(':')}:$name"
    return if (':' in owner && local in profiles) local else name
}

private fun MapNode.sections(key: String) =
    (get(key) as? MapNode)?.entries.orEmpty().mapValues { it.value.value as MapNode }

private class ProfileReader(
    private val errors: MutableList<Diagnostic>,
) {
    private val values = ValueParser(errors)

    private fun MapNode.ticks(
        key: String,
        default: Int = 0,
    ): Int {
        val node = get(key) ?: return default
        val ticks = values.duration(node)?.ticks ?: default.toLong()
        if (ticks !in 0..Int.MAX_VALUE.toLong()) errors.wrong(node, "invalid clip time")
        return ticks.toInt()
    }

    fun read(tree: MapNode): AnimationProfile {
        val roles =
            tree
                .sections("contexts")
                .flatMap { (context, node) ->
                    texts(node).map { (role, clip) -> "$context.$role" to clip }
                }.toMap()
        val speeds =
            texts(tree["speeds"] as? MapNode).mapValues { (_, text) ->
                val speed = text.toDoubleOrNull() ?: 0.0
                if (speed <= 0 ||
                    !speed.isFinite()
                ) {
                    errors.wrong(tree, "expected a positive speed in blocks per second")
                }
                speed
            }
        return AnimationProfile(
            roles,
            tree.sections("transitions").mapValues { (key, node) -> transition(key, node) },
            tree.sections("layers").mapValues { (_, node) -> layer(node) },
            tree.sections("markers").mapValues { (clip, _) ->
                (tree["markers"] as MapNode)
                    .sections(clip)
                    .map { (time, node) ->
                        marker(time, node)
                    }.sortedBy { it.tick }
            },
            speeds,
            strings(tree["idle_variants"]),
        )
    }

    private fun marker(
        time: String,
        node: MapNode,
    ): ClipMarker {
        val tick = time.removeSuffix("t").toIntOrNull()
        if (tick == null || tick < 0) errors.wrong(node, "marker time must be a nonnegative tick")
        val particle = node.text("particle")
        if (particle != null && Particle.entries.none { it.name == particle && it.dataType == Void::class.java }) {
            errors.wrong(node, "expected a particle without extra data")
        }
        return ClipMarker(tick ?: 0, node.text("event").orEmpty(), node.text("sound"), particle)
    }

    private fun layer(node: MapNode): AnimationLayer {
        val bones = strings(node["bones"]).toSet()
        val priority = node.text("priority")?.toIntOrNull() ?: 1
        if (bones.isEmpty() || priority <= 0) errors.wrong(node, "a layer needs bones and positive priority")
        return AnimationLayer(
            node.text("clip").orEmpty(),
            bones,
            strings(node["enabled_in"]).toSet(),
            priority,
            node.ticks("interval"),
        )
    }

    private fun transition(
        key: String,
        node: MapNode,
    ): Transition {
        val duration = node.ticks("duration")
        if (key != "default" && !key.matches(Regex("\\S+ -> \\S+"))) errors.wrong(node, "expected 'from -> to'")
        if (node["animation"] != null &&
            duration <= 0
        ) {
            errors.wrong(node, "a transition clip needs a positive duration")
        }
        val blend = node.ticks("blend")
        return Transition(
            node.text("animation"),
            duration,
            node.ticks("blend_in", blend),
            node.ticks("blend_out", blend),
            node.text("interrupt").toBoolean(),
            node.text("sync").toBoolean(),
        )
    }
}
