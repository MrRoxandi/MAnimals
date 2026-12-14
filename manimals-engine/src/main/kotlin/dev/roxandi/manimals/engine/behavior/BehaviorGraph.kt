package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.config.format

/**
 * The graph of a [CompiledBehavior] as text for a diagram tool. Every node and every edge carries the file, line and
 * column it came from, so a wrong transition can be found without reading the whole config.
 */
@Suppress("ReturnCount", "TooManyFunctions", "StringShouldBeRawString")
object BehaviorGraph {
    /** Mermaid `stateDiagram-v2`. */
    fun mermaid(behavior: CompiledBehavior): String {
        val out = StringBuilder("stateDiagram-v2\n")
        behavior.regions.forEach { region ->
            out
                .append("  state \"")
                .append(region.name)
                .append("\" as ")
                .append(id(region.name))
                .append(" {\n")
            out.append("    [*] --> ").append(id(region.initial.path)).append('\n')
            edges(region.transitions, id(region.name), "    ", out)
            region.states.forEach { mermaidState(it, "    ", out) }
            out.append("  }\n")
        }
        return out.toString()
    }

    /** Graphviz DOT. */
    fun dot(behavior: CompiledBehavior): String {
        val out = StringBuilder("digraph \"").append(quote(behavior.id)).append("\" {\n")
        out.append("  node [shape=box];\n")
        behavior.states.values.forEach { state ->
            out
                .append("  \"")
                .append(quote(state.path))
                .append("\" [label=\"")
                .append(quote(state.path))
                .append("\\n")
                .append(quote(state.source.toString()))
                .append("\"];\n")
        }
        behavior.regions.forEach { region ->
            out
                .append("  \"")
                .append(quote(region.name))
                .append("\" [label=\"")
                .append(quote(region.name))
                .append("\\nregion\", shape=ellipse];\n")
            dotEdges(region.transitions, region.name, out)
            region.states.forEach { dotState(it, out) }
        }
        out.append("}\n")
        return out.toString()
    }

    private fun mermaidState(
        state: State,
        indent: String,
        out: StringBuilder,
    ) {
        val node = id(state.path)
        out
            .append(indent)
            .append("%% ")
            .append(state.path)
            .append(" at ")
            .append(state.source)
            .append('\n')
        if (state.children.isEmpty()) {
            out
                .append(
                    indent,
                ).append(
                    "state \"",
                ).append(escape(state.path.substringAfterLast('/')))
                .append("\" as ")
                .append(node)
                .append('\n')
        } else {
            out
                .append(
                    indent,
                ).append(
                    "state \"",
                ).append(escape(state.path.substringAfterLast('/')))
                .append("\" as ")
                .append(node)
                .append(" {\n")
            state.initial?.let {
                out
                    .append(indent)
                    .append("  [*] --> ")
                    .append(id(it.path))
                    .append('\n')
            }
            edges(state.transitions, node, "$indent  ", out)
            state.children.forEach { mermaidState(it, "$indent  ", out) }
            out.append(indent).append("}\n")
        }
        state.choose?.options?.forEach { option ->
            out
                .append(indent)
                .append(node)
                .append(" --> ")
                .append(id(option.target))
                .append(" : choose ")
                .append(escape(option.score.jexl))
            option.condition?.let { out.append(" ?").append(escape(it.jexl)) }
            out.append('\n')
        }
    }

    private fun edges(
        transitions: List<Transition>,
        from: String,
        indent: String,
        out: StringBuilder,
    ) {
        transitions.forEach { transition ->
            out
                .append(indent)
                .append(from)
                .append(" --> ")
                .append(id(transition.target))
                .append(" : ")
                .append(escape(label(transition)))
                .append('\n')
        }
    }

    private fun dotState(
        state: State,
        out: StringBuilder,
    ) {
        dotEdges(state.transitions, state.path, out)
        state.choose?.options?.forEach { option ->
            out
                .append("  \"")
                .append(quote(state.path))
                .append("\" -> \"")
                .append(quote(option.target))
                .append("\" [label=\"choose ")
                .append(quote(option.score.jexl))
            option.condition?.let { out.append(" ?").append(quote(it.jexl)) }
            out.append("\\n").append(quote(option.source.toString())).append("\"];\n")
        }
        state.children.forEach { dotState(it, out) }
    }

    private fun dotEdges(
        transitions: List<Transition>,
        from: String,
        out: StringBuilder,
    ) {
        transitions.forEach { transition ->
            out
                .append("  \"")
                .append(quote(from))
                .append("\" -> \"")
                .append(quote(transition.target))
                .append("\" [label=\"")
                .append(quote(label(transition)))
                .append("\\n")
                .append(quote(transition.source.toString()))
                .append("\"];\n")
        }
    }

    private fun label(transition: Transition): String {
        val text =
            StringBuilder(
                when (val trigger = transition.trigger) {
                    is Trigger.On -> "on " + name(trigger.event)
                    is Trigger.When -> "when " + trigger.condition.jexl
                    is Trigger.After -> "after " + range(trigger.ticks)
                    Trigger.Done -> "done"
                },
            )
        transition.guard?.let { text.append(" ?").append(it.jexl) }
        transition.chance?.let { text.append(" (chance ").append(it).append(')') }
        return text.toString()
    }

    private fun name(call: Call): String =
        if (call.args.isEmpty()) {
            call.name
        } else {
            call.name + call.args.entries.joinToString(", ", "{", "}") { (key, value) -> "$key=$value" }
        }

    private fun range(range: ValueRange<Ticks>): String =
        if (range.from == range.to) range.from.format() else range.from.format() + ".." + range.to.format()

    private fun id(path: String): String = path.replace('/', '_').replace('-', '_')

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\"", "#quot;").replace("\n", " ")

    private fun quote(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")
}
