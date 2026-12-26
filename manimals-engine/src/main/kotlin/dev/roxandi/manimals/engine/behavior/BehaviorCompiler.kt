package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.config.closest
import dev.roxandi.manimals.engine.config.readNumber
import dev.roxandi.manimals.engine.config.shorten
import dev.roxandi.manimals.engine.expr.CompiledExpr
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.quill.actions.ActionLine
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.LayerStack
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapEntry
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.MergeRules
import dev.roxandi.quill.core.Merger
import dev.roxandi.quill.core.PatchApplier
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.TemplateResolver
import dev.roxandi.quill.core.DiagnosticCode as QuillCode

private val NAME = Regex("[A-Za-z0-9_-]+")
private val PATH = Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")

private val ROOT_KEYS =
    setOf(
        "id",
        "extends",
        "params",
        "abstract",
        "regions",
        "vars",
        "triggers",
        "override",
        "add",
        "remove",
        "emotions",
        "idle_variants",
        "add_templates",
    )
private val REGION_KEYS = setOf("initial", "states", "transitions", "interrupts")

// The region whose state the leading emotion sets (R-EMO-02); the runtime enters its states, not a transition.
private const val MOOD_REGION = "mood"
private val STATE_KEYS =
    setOf(
        "initial",
        "states",
        "final",
        "on_enter",
        "on_exit",
        "goal",
        "animation",
        "enter_anim",
        "exit_anim",
        "posture",
        "min_time",
        "max_time",
        "cooldown",
        "choose",
        "history",
        "tags",
        "blocks",
        "class",
        "params",
        "abstract",
        "transitions",
        "interrupts",
        "on",
        "when",
        "after",
    )
private val TRIGGER_KEYS = setOf("on", "when", "after")
private val TRANSITION_KEYS = TRIGGER_KEYS + setOf("to", "->", "if", "do", "priority", "chance")
private val CHOOSE_KEYS = setOf("inertia", "noise", "threshold", "every", "options")
private val VAR_KEYS = setOf("type", "initial", "decay", "ttl")
private val REACTION_KEYS = setOf("on", "if", "do")

// The defaults of R-BHV-12 and R-BHV-13.
private const val INERTIA = 0.15
private const val NOISE = 0.05
private const val THRESHOLD = 0.05
private val EVERY = Ticks(40)

/**
 * Compiles behavior files and the `behavior` section of a species into an immutable [CompiledBehavior]
 * (DSL §5, R-BHV-01 … R-BHV-04, R-BHV-09, R-BHV-17, R-BHV-18, R-BHV-22). [files] are the behavior templates by id.
 * [speciesParams] are the parameters of the species file: the `behavior` section is substituted with them and with
 * the parameters of its behavior templates. [animations] is what the model has, or null to skip that check.
 */
class BehaviorCompiler(
    private val files: Map<String, MapNode>,
    private val registries: BehaviorRegistries,
    private val expressions: ExpressionCompiler,
    private val patches: PatchApplier,
    private val constants: Map<String, RawNode> = emptyMap(),
) {
    fun compile(
        id: String,
        behavior: MapNode,
        speciesParams: Map<String, RawNode> = emptyMap(),
        animations: Set<String>? = null,
        diagnostics: MutableList<Diagnostic>,
        /** Templates a stage of the species adds on top of the `extends` of the section (P3-01). */
        templates: List<String> = emptyList(),
    ): CompiledBehavior? = Run(diagnostics, animations).compile(id, behavior, speciesParams, templates)

    private class Ref(
        val path: String,
        val at: SourcePos,
        val region: String,
    )

    @Suppress(
        "ReturnCount",
        "TooManyFunctions",
        "LargeClass",
        "CyclomaticComplexMethod",
        "LoopWithTooManyJumpStatements",
    )
    private inner class Run(
        private val diagnostics: MutableList<Diagnostic>,
        private val animations: Set<String>?,
    ) {
        private val values = ValueParser(diagnostics)
        private val actions = ActionParser(diagnostics, registries, expressions, values)
        private val history = HashMap<String, Boolean>()
        private val refs = ArrayList<Ref>()
        private val all = LinkedHashMap<String, State>()

        fun compile(
            id: String,
            behavior: MapNode,
            speciesParams: Map<String, RawNode>,
            templates: List<String>,
        ): CompiledBehavior? {
            val before = diagnostics.size
            val resolver = TemplateResolver(mapOf("behaviors" to files), constants, patches, GAME_VALUES)
            val sink = DiagnosticSink()
            val root = withParams(addTemplates(behavior, templates), speciesParams)
            // The inline section is not a behaviors/ file, even when one has the same id.
            val local = id.substringAfter(':')
            val resolved = resolver.resolve("behaviors", id.removeSuffix(local) + "/$local", root, sink)
            if (resolved == null) {
                diagnostics += sink.diagnostics
                return null
            }
            // Behavior templates compose: every one may add transitions to the same state.
            val merged =
                LayerStack.merge(
                    resolved.layers,
                    sink,
                    GAME_VALUES,
                    MergeRules(accumulate = setOf("transitions", "interrupts")),
                )
            // A parameter of the species is resolved by this deferred section, not by the template chain.
            diagnostics += sink.diagnostics.filterNot { it.code == QuillCode.UNUSED_PARAM }
            checkKeys(merged, ROOT_KEYS, "behavior")
            val regionsNode = merged["regions"] as? MapNode
            if (regionsNode == null) {
                diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing key \"regions\"", merged.pos)
                return null
            }
            var regions = regions(changes(regionsNode, merged))
            regions = sugar(merged, regions)
            index(regions)
            checkRefs()
            checkAnimations()
            regions.forEach { region ->
                checkReachable(region)
                checkDeadEnds(region)
                checkCycle(region)
            }
            all.values.filter { it.abstract }.forEach {
                diagnostics +=
                    Diagnostic(
                        DiagnosticCode.ABSTRACT_STATE,
                        "the abstract state ${it.path} is not implemented",
                        it.source,
                    )
            }
            val vars = vars(merged["vars"])
            val triggers = reactions(merged["triggers"])
            checkActions(regions, triggers, vars)
            if (failed(before)) return null
            return CompiledBehavior(id, regions, all.toMap(), vars, triggers, actions.placeholders.toSet())
        }

        private fun failed(before: Int) = diagnostics.drop(before).any { it.severity == Severity.ERROR }

        // ---- templates and the changes of a species ----

        private fun addTemplates(
            root: MapNode,
            fromStage: List<String>,
        ): MapNode {
            val names = templatesOf(root["add_templates"]) + fromStage
            if (names.isEmpty()) return root
            val extra = ListNode(names.map { ScalarNode(it, ScalarType.STRING, root.pos) }, root.pos)
            val extends = root["extends"]
            val items =
                when (extends) {
                    null -> {
                        extra.items
                    }

                    is ListNode -> {
                        extends.items + extra.items
                    }

                    is ScalarNode -> {
                        listOf(extends) + extra.items
                    }

                    else -> {
                        wrong(extends.pos, "extends takes template names")
                        return root
                    }
                }
            val entries = LinkedHashMap(root.entries)
            entries.remove("add_templates")
            entries["extends"] =
                MapEntry(ScalarNode("extends", ScalarType.STRING, root.pos), ListNode(items, extra.pos))
            return MapNode(entries, root.pos)
        }

        private fun withParams(
            root: MapNode,
            params: Map<String, RawNode>,
        ): MapNode {
            if (params.isEmpty()) return root
            val own = root["params"] as? MapNode
            val merged = LinkedHashMap<String, MapEntry>()
            params.forEach { (name, value) ->
                merged[name] = MapEntry(ScalarNode(name, ScalarType.STRING, root.pos), value)
            }
            own?.entries?.forEach { (name, entry) -> merged[name] = entry }
            val entries = LinkedHashMap(root.entries)
            entries["params"] =
                MapEntry(
                    ScalarNode("params", ScalarType.STRING, root.pos),
                    MapNode(merged, own?.pos ?: root.pos),
                )
            return MapNode(entries, root.pos)
        }

        private fun templatesOf(node: RawNode?): List<String> =
            when (node) {
                null -> {
                    emptyList()
                }

                is ScalarNode -> {
                    when {
                        node.type == ScalarType.STRING && node.value.isNotBlank() -> {
                            listOf(node.value)
                        }

                        node.type == ScalarType.NULL -> {
                            emptyList()
                        }

                        else -> {
                            wrong(node.pos, "a template name is a text")
                            emptyList()
                        }
                    }
                }

                is ListNode -> {
                    node.items.mapNotNull { item ->
                        val scalar = item as? ScalarNode
                        when {
                            scalar == null || (scalar.type != ScalarType.STRING && scalar.type != ScalarType.NULL) -> {
                                wrong(item.pos, "a template name is a text")
                                null
                            }

                            scalar.type == ScalarType.NULL -> {
                                null
                            }

                            else -> {
                                scalar.value
                            }
                        }
                    }
                }

                else -> {
                    wrong(node.pos, "add_templates is a list of behavior templates")
                    emptyList()
                }
            }

        /** `override`, `add` and `remove` of a species behavior section (DSL §5.2). */
        private fun changes(
            regions: MapNode,
            root: MapNode,
        ): MapNode {
            var tree: RawNode = regions
            root["override"]?.let { node ->
                val map = node as? MapNode
                if (map == null) {
                    wrong(node.pos, "override is a map of paths")
                } else {
                    map.entries.forEach { (path, entry) ->
                        val replaced = overrideAt(tree, path.split('.'), entry.value)
                        if (replaced == null) {
                            diagnostics +=
                                Diagnostic(
                                    DiagnosticCode.WRONG_VALUE,
                                    "override: there is no path \"$path\"",
                                    entry.key.pos,
                                )
                        } else {
                            tree = replaced
                        }
                    }
                }
            }
            root["add"]?.let { node ->
                val map = node as? MapNode
                if (map == null) {
                    wrong(node.pos, "add is a map of paths")
                } else {
                    map.entries.forEach { (path, entry) ->
                        val added = addAt(tree, path.split('.'), entry.value)
                        if (added == null) {
                            diagnostics +=
                                Diagnostic(DiagnosticCode.WRONG_VALUE, "add: there is no path \"$path\"", entry.key.pos)
                        } else {
                            tree = added
                        }
                    }
                }
            }
            root["remove"]?.let { node ->
                val paths = ((node as? ListNode)?.items ?: listOf(node)).mapNotNull { (it as? ScalarNode)?.value }
                if (paths.isEmpty()) wrong(node.pos, "remove is a list of paths")
                paths.forEach { path ->
                    val removed = removeAt(tree, path.split('.'))
                    if (removed == null) {
                        diagnostics +=
                            Diagnostic(DiagnosticCode.WRONG_VALUE, "remove: there is no path \"$path\"", node.pos)
                    } else {
                        tree = removed
                    }
                }
            }
            return tree as? MapNode ?: regions
        }

        private fun overrideAt(
            node: RawNode,
            path: List<String>,
            value: RawNode,
        ): RawNode? {
            if (path.isEmpty()) return value
            val key = path.first()
            if (path.size == 1) return replaceChild(node, key, value)
            val child = childAt(node, key) ?: return null
            val replaced = overrideAt(child, path.drop(1), value) ?: return null
            return withChild(node, key, replaced)
        }

        private fun addAt(
            node: RawNode,
            path: List<String>,
            value: RawNode,
        ): RawNode? {
            val key = path.first()
            if (path.size == 1) return addChild(node, key, value)
            val child = childAt(node, key) ?: return null
            val added = addAt(child, path.drop(1), value) ?: return null
            return withChild(node, key, added)
        }

        private fun removeAt(
            node: RawNode,
            path: List<String>,
        ): RawNode? {
            val key = path.first()
            if (path.size == 1) return removeChild(node, key)
            val child = childAt(node, key) ?: return null
            val removed = removeAt(child, path.drop(1)) ?: return null
            return withChild(node, key, removed)
        }

        // A segment names a key of the map, a state of its `states` or an option of a list of one-key maps.
        private fun childAt(
            node: RawNode,
            key: String,
        ): RawNode? =
            when (node) {
                is MapNode -> node[key] ?: (node["states"] as? MapNode)?.get(key)
                is ListNode -> node.items.firstNotNullOfOrNull { item -> itemOf(item, key) }
                is ScalarNode -> null
            }

        private fun itemOf(
            node: RawNode,
            key: String,
        ): RawNode? {
            val map = node as? MapNode ?: return null
            return if (map.entries.keys == setOf(key)) map[key] else null
        }

        private fun withChild(
            node: RawNode,
            key: String,
            value: RawNode,
        ): RawNode? =
            when (node) {
                is MapNode -> {
                    val states = node["states"] as? MapNode
                    when {
                        key in node.entries -> {
                            withEntry(node, key, value)
                        }

                        states != null && key in states.entries -> {
                            withEntry(
                                node,
                                "states",
                                withEntry(states, key, value),
                            )
                        }

                        else -> {
                            withEntry(node, key, value)
                        }
                    }
                }

                is ListNode -> {
                    node.copy(
                        items =
                            node.items.map { item ->
                                val found = item as? MapNode
                                if (found != null && itemOf(found, key) != null) withEntry(found, key, value) else item
                            },
                    )
                }

                is ScalarNode -> {
                    null
                }
            }

        // `override` replaces what is there: a misspelled name must not become a new state or do nothing.
        private fun replaceChild(
            node: RawNode,
            key: String,
            value: RawNode,
        ): RawNode? = if (childAt(node, key) == null) null else withChild(node, key, value)

        private fun addChild(
            node: RawNode,
            key: String,
            value: RawNode,
        ): RawNode? {
            if (node !is MapNode) return null
            val direct = node[key]
            val states = node["states"] as? MapNode
            val inStates = states?.get(key)
            val old = direct ?: inStates
            val added =
                when {
                    old == null -> value
                    old is MapNode && value is MapNode -> Merger(DiagnosticSink(), GAME_VALUES).merge(old, value)
                    old is ListNode && value is ListNode -> ListNode(old.items + value.items, value.pos)
                    else -> return null
                }
            return when {
                direct != null || states == null || inStates == null -> withEntry(node, key, added)
                else -> withEntry(node, "states", withEntry(states, key, added))
            }
        }

        private fun removeChild(
            node: RawNode,
            key: String,
        ): RawNode? =
            when (node) {
                is MapNode -> {
                    val entries = LinkedHashMap(node.entries)
                    if (entries.remove(key) != null) {
                        MapNode(entries, node.pos)
                    } else {
                        val states = node["states"] as? MapNode
                        when {
                            states == null || key !in states.entries -> {
                                null
                            }

                            else -> {
                                withEntry(
                                    node,
                                    "states",
                                    MapNode(LinkedHashMap(states.entries).also { it.remove(key) }, states.pos),
                                )
                            }
                        }
                    }
                }

                is ListNode -> {
                    val kept = node.items.filterNot { itemOf(it, key) != null }
                    if (kept.size == node.items.size) null else ListNode(kept, node.pos)
                }

                is ScalarNode -> {
                    null
                }
            }

        private fun withEntry(
            map: MapNode,
            key: String,
            value: RawNode,
        ): MapNode {
            val entries = LinkedHashMap(map.entries)
            val old = entries[key]
            entries[key] = (old ?: MapEntry(ScalarNode(key, ScalarType.STRING, value.pos), value)).copy(value = value)
            return MapNode(entries, map.pos)
        }

        // ---- states ----

        private fun regions(node: MapNode): List<Region> =
            node.entries.mapNotNull { (name, entry) ->
                val body = entry.value as? MapNode
                if (body == null) {
                    wrong(entry.value.pos, "a region is a map")
                    null
                } else {
                    region(name, body)
                }
            }

        private fun region(
            name: String,
            node: MapNode,
        ): Region? {
            if (!NAME.matches(name)) {
                wrong(node.pos, "not a region name: $name")
                return null
            }
            checkKeys(node, REGION_KEYS, "region $name")
            val children = states(node["states"], name, null, emptyList())
            if (children.isEmpty()) {
                wrong(node.pos, "region $name has no states")
                return null
            }
            val initial = initial(node["initial"], children) ?: return null
            return Region(
                name,
                children,
                initial,
                transitions(node["transitions"], name, name, emptyList()),
                transitions(node["interrupts"], name, name, emptyList()),
            )
        }

        private fun states(
            node: RawNode?,
            region: String,
            parentPath: String?,
            ancestors: List<String>,
        ): List<State> {
            if (node == null) return emptyList()
            val map = node as? MapNode
            if (map == null) {
                wrong(node.pos, "states is a map of names")
                return emptyList()
            }
            return map.entries.mapNotNull { (name, entry) ->
                val body = entry.value as? MapNode
                if (body == null) {
                    wrong(entry.value.pos, "a state is a map")
                    null
                } else {
                    state(name, entry.key.pos, body, region, parentPath, ancestors)
                }
            }
        }

        @Suppress("LongMethod")
        private fun state(
            name: String,
            at: SourcePos,
            node: MapNode,
            region: String,
            parentPath: String?,
            ancestors: List<String>,
        ): State? {
            if (!NAME.matches(name)) {
                wrong(at, "not a state name: $name")
                return null
            }
            val path = if (parentPath == null) "$region/$name" else "$parentPath/$name"
            checkKeys(node, STATE_KEYS, "state $name") { it == "on_tick" || it.startsWith("on_tick{") }
            val stateHistory = history(node["history"])
            history[path] = stateHistory != null
            val statesNode = node["states"]
            if (statesNode is MapNode && statesNode.entries.isEmpty()) {
                wrong(statesNode.pos, "a composite state needs states")
            }
            val children = states(statesNode, region, path, ancestors + path)
            val declaredInitial = node["initial"]
            val initialState =
                when {
                    children.isNotEmpty() -> {
                        initial(declaredInitial, children) ?: return null
                    }

                    declaredInitial != null -> {
                        wrong(declaredInitial.pos, "only a composite state has an initial state")
                        return null
                    }

                    else -> {
                        null
                    }
                }
            val abstract = flag(node["abstract"])
            val siblingParent = parentPath ?: region
            val classNode = node["class"]
            val classId =
                classNode?.let { found ->
                    val text = textOf(found)
                    val word = text?.let { registries.states.find(it) }
                    when {
                        text == null -> {
                            null
                        }

                        word == null -> {
                            diagnostics +=
                                Diagnostic(
                                    DiagnosticCode.UNKNOWN_ACTION,
                                    "unknown behavior state \"${shorten(text)}\"",
                                    found.pos,
                                    closest(text, registries.states.ids)?.let { hint -> "did you mean \"$hint\"?" },
                                )
                            null
                        }

                        !registries.states.available(word) -> {
                            diagnostics +=
                                Diagnostic(
                                    DiagnosticCode.MISSING_PLUGIN,
                                    "\"${shorten(text)}\" needs the plugin ${word.plugin}",
                                    found.pos,
                                )
                            null
                        }

                        else -> {
                            text
                        }
                    }
                }
            val transitions =
                transitions(node["transitions"], siblingParent, region, ancestors) +
                    TRIGGER_KEYS.mapNotNull { key ->
                        node[key]?.let { short(key, it, siblingParent, region, ancestors) }
                    }
            return State(
                name = name,
                path = path,
                source = at,
                parentPath = parentPath,
                children = children,
                initial = initialState,
                animation = textOf(node["animation"]),
                animationVariants = emptyList(),
                enterAnim = textOf(node["enter_anim"]),
                exitAnim = textOf(node["exit_anim"]),
                posture = textOf(node["posture"]),
                minTime = node["min_time"]?.let { values.duration(it) },
                maxTime = node["max_time"]?.let { values.duration(it) },
                cooldown = node["cooldown"]?.let { values.duration(it) },
                tags = tagNames(node["tags"]),
                blocks = names(node["blocks"]),
                history = stateHistory,
                final = flag(node["final"]),
                classId = classId,
                goal = node["goal"]?.let { actions.goal(it) },
                params = params(node["params"], classId),
                // A composite state chooses among its children, a leaf among its siblings (R-BHV-12).
                choose = node["choose"]?.let { choose(it, if (children.isEmpty()) siblingParent else path, region) },
                onEnter = actions.actions(node["on_enter"]),
                onExit = actions.actions(node["on_exit"]),
                onTick = onTick(node),
                transitions = transitions,
                interrupts = transitions(node["interrupts"], siblingParent, region, ancestors),
                abstract = abstract,
            )
        }

        private fun params(
            node: RawNode?,
            classId: String?,
        ): Map<String, String> {
            if (node == null) return emptyMap()
            val map = node as? MapNode
            if (map == null || classId == null) {
                wrong(node.pos, "params is a map of values of a state with class")
                return emptyMap()
            }
            val fields =
                registries.states
                    .find(classId)
                    ?.args
                    ?.fields
                    .orEmpty()
            return map.entries
                .mapNotNull { (name, entry) ->
                    val value = textOf(entry.value) ?: return@mapNotNull null
                    val choices = fields[name]?.type as? WordsOf
                    if (fields.isNotEmpty() && name !in fields) {
                        wrong(entry.key.pos, "unknown parameter ${shorten(name)} for $classId")
                    } else if (choices != null && value !in choices.options) {
                        val message = "$classId.$name expected one of ${choices.options}, got ${shorten(value)}"
                        wrong(entry.value.pos, message)
                    }
                    name to value
                }.toMap()
        }

        private fun initial(
            node: RawNode?,
            children: List<State>,
        ): State? {
            if (node == null) return children.first()
            val scalar = node as? ScalarNode
            if (scalar == null) {
                wrong(node.pos, "initial is a state name")
                return null
            }
            val found = children.firstOrNull { it.name == scalar.value }
            if (found == null) wrong(node.pos, "there is no state ${shorten(scalar.value)}")
            return found
        }

        // ---- transitions ----

        private fun transitions(
            node: RawNode?,
            siblingParent: String,
            region: String,
            ancestors: List<String>,
        ): List<Transition> {
            if (node == null) return emptyList()
            val items = (node as? ListNode)?.items ?: listOf(node)
            return items.mapNotNull { transition(it, siblingParent, region, ancestors) }
        }

        private fun transition(
            node: RawNode,
            siblingParent: String,
            region: String,
            ancestors: List<String>,
        ): Transition? =
            when (node) {
                is ScalarNode -> {
                    short(null, node, siblingParent, region, ancestors)
                }

                is MapNode -> {
                    if (node.entries.keys == setOf("on") || node.entries.keys == setOf("when") ||
                        node.entries.keys == setOf("after")
                    ) {
                        val key = node.entries.keys.single()
                        val value = node[key]!!
                        if (value is ScalarNode) {
                            short(key, value, siblingParent, region, ancestors)
                        } else {
                            long(node, siblingParent, region, ancestors)
                        }
                    } else {
                        long(node, siblingParent, region, ancestors)
                    }
                }

                is ListNode -> {
                    wrong(node.pos, "a transition is a line or a map")
                    null
                }
            }

        /** A one-line transition, either `on: damaged -> panic` or, with [key], `damaged -> panic`. */
        private fun short(
            key: String?,
            node: RawNode,
            siblingParent: String,
            region: String,
            ancestors: List<String>,
        ): Transition? {
            val scalar = node as? ScalarNode
            if (scalar == null) return wrong(node.pos, "a transition in a state is one line")
            val line = ActionLine(scalar.value, scalar.pos)
            val start = line.skipSpaces(0)
            val arrow = line.text.indexOf("->")
            if (arrow < 0) return wrong(line.at(start), "a transition needs -> and a target")
            val (triggerKey, argStart) =
                if (key == null) {
                    val colon = line.text.indexOf(':')
                    if (colon < 0 ||
                        colon > arrow
                    ) {
                        return wrong(line.at(start), "a transition starts with on, when or after")
                    }
                    line.text.substring(0, colon).trim() to line.skipSpaces(colon + 1)
                } else {
                    key to start
                }
            if (triggerKey !in TRIGGER_KEYS) {
                return wrong(line.at(start), "a transition starts with on, when or after")
            }
            val arg = line.text.substring(argStart, arrow).trim()
            val trigger = trigger(triggerKey, arg, line.at(argStart)) ?: return null
            return tail(line, arrow + 2, trigger, siblingParent, region, ancestors)
        }

        private fun tail(
            line: ActionLine,
            from: Int,
            trigger: Trigger,
            siblingParent: String,
            region: String,
            ancestors: List<String>,
        ): Transition? {
            val start = line.skipSpaces(from)
            val question = line.text.indexOf('?', start)
            var condition: CompiledExpr<Boolean>? = null
            val targetText: String
            if (question < 0) {
                targetText = line.text.substring(start).trim()
            } else {
                targetText = line.text.substring(start, question).trim()
                val conditionStart = line.skipSpaces(question + 1)
                if (conditionStart == line.text.length) return wrong(line.at(question), "empty condition")
                condition =
                    actions.condition(line.text.substring(conditionStart), line.at(conditionStart)) ?: return null
            }
            val target = target(targetText, line.at(start), siblingParent, region, ancestors) ?: return null
            refs += Ref(target.first, line.at(start), region)
            return Transition(trigger, target.first, target.second, null, null, 0, emptyList(), line.base)
        }

        private fun trigger(
            key: String,
            arg: String,
            at: SourcePos,
        ): Trigger? =
            when (key) {
                "on" -> {
                    when (arg) {
                        "done" -> Trigger.Done
                        else -> actions.event(ScalarNode(arg, ScalarType.STRING, at))?.let { Trigger.On(it) }
                    }
                }

                "when" -> {
                    actions.condition(arg, at)?.let { Trigger.When(it) }
                }

                "after" -> {
                    if (".." in arg) {
                        actions.durationRange(ScalarNode(arg, ScalarType.STRING, at))?.let { Trigger.After(it) }
                    } else {
                        actions
                            .duration(
                                ScalarNode(arg, ScalarType.STRING, at),
                            )?.let { Trigger.After(ValueRange(it, it)) }
                    }
                }

                else -> {
                    wrong(at, "unknown trigger $key")
                }
            }

        @Suppress("LongMethod")
        private fun long(
            map: MapNode,
            siblingParent: String,
            region: String,
            ancestors: List<String>,
        ): Transition? {
            checkKeys(map, TRANSITION_KEYS, "transition")
            val present = TRIGGER_KEYS.filter { it in map.entries }
            if (present.size != 1) {
                diagnostics +=
                    Diagnostic(
                        if (present.isEmpty()) DiagnosticCode.MISSING_KEY else DiagnosticCode.WRONG_VALUE,
                        "a transition has one of on, when or after",
                        map.pos,
                    )
                return null
            }
            val key = present.single()
            val node = map[key]!!
            if (key in TRIGGER_KEYS && (node as? ScalarNode)?.value?.contains("->") == true) {
                // The one line of a trigger may be mixed with the other keys of the long form.
                val short = short(key, node, siblingParent, region, ancestors) ?: return null
                var guard = short.guard
                map["if"]?.let {
                    val text = textOf(it)
                    if (text == null) return null
                    guard = actions.condition(text, it.pos) ?: return null
                }
                return short.copy(
                    guard = guard,
                    chance = map["chance"]?.let { actions.chance(it) },
                    priority = map["priority"]?.let { whole(it) } ?: 0,
                    actions = actions.actions(map["do"]),
                )
            }
            val trigger =
                when (key) {
                    "on" -> {
                        if ((node as? ScalarNode)?.value == "done") {
                            Trigger.Done
                        } else {
                            actions.event(node)?.let { Trigger.On(it) }
                        }
                    }

                    "when" -> {
                        val text = textOf(node)
                        if (text == null) {
                            wrong(node.pos, "a condition is a text")
                            null
                        } else {
                            actions.condition(text, node.pos)?.let { Trigger.When(it) }
                        }
                    }

                    else -> {
                        if ((node as? ScalarNode)?.value?.contains("..") == true) {
                            actions.durationRange(node)?.let { Trigger.After(it) }
                        } else {
                            actions.duration(node)?.let { Trigger.After(ValueRange(it, it)) }
                        }
                    }
                } ?: return null
            val targetNode = map["to"] ?: map["->"]
            if (targetNode == null) {
                diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing \"to\"", map.pos)
                return null
            }
            val text = textOf(targetNode)
            if (text == null) return wrong(targetNode.pos, "a target is a state path")
            val target = target(text, targetNode.pos, siblingParent, region, ancestors) ?: return null
            refs += Ref(target.first, targetNode.pos, region)
            val guard =
                map["if"]?.let {
                    val condition = textOf(it)
                    if (condition == null) {
                        wrong(it.pos, "a condition is a text")
                        null
                    } else {
                        actions.condition(condition, it.pos) ?: return null
                    }
                }
            return Transition(
                trigger = trigger,
                target = target.first,
                history = target.second,
                guard = guard,
                chance = map["chance"]?.let { actions.chance(it) },
                priority = map["priority"]?.let { whole(it) } ?: 0,
                actions = actions.actions(map["do"]),
                source = map.pos,
            )
        }

        private fun target(
            text: String,
            at: SourcePos,
            siblingParent: String,
            region: String,
            ancestors: List<String>,
        ): Pair<String, Boolean>? {
            if (text.isEmpty()) {
                diagnostics += Diagnostic(DiagnosticCode.UNKNOWN_TARGET, "a transition needs a target", at)
                return null
            }
            if (text == "@history") {
                val ancestor = ancestors.lastOrNull { history[it] == true }
                if (ancestor == null) {
                    diagnostics +=
                        Diagnostic(DiagnosticCode.UNKNOWN_TARGET, "there is no enclosing state with history", at)
                    return null
                }
                return ancestor to true
            }
            val root = text.startsWith('^')
            val path = text.removePrefix("^")
            if (!PATH.matches(path)) {
                diagnostics += Diagnostic(DiagnosticCode.UNKNOWN_TARGET, "not a state path: \"${shorten(text)}\"", at)
                return null
            }
            return (if (root) "$region/$path" else "$siblingParent/$path") to false
        }

        // ---- choose ----

        private fun choose(
            node: RawNode,
            siblingParent: String,
            region: String,
        ): Choose? {
            val map = node as? MapNode
            if (map == null) return wrong(node.pos, "choose is a map")
            checkKeys(map, CHOOSE_KEYS, "choose")
            val optionsNode = map["options"]
            if (optionsNode == null) {
                diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing \"options\"", map.pos)
                return null
            }
            val items = (optionsNode as? ListNode)?.items ?: listOf(optionsNode)
            val options = items.mapNotNull { option(it, siblingParent, region) }
            if (options.isEmpty()) return wrong(optionsNode.pos, "choose needs at least one option")
            return Choose(
                inertia = map["inertia"]?.let { number(it) } ?: INERTIA,
                noise = map["noise"]?.let { number(it) } ?: NOISE,
                threshold = map["threshold"]?.let { number(it) } ?: THRESHOLD,
                every = map["every"]?.let { values.duration(it) } ?: EVERY,
                options = options,
                source = map.pos,
            )
        }

        private fun option(
            node: RawNode,
            siblingParent: String,
            region: String,
        ): Option? {
            val map = node as? MapNode
            val entry = map?.entries?.values?.singleOrNull()
            if (entry == null) {
                wrong(node.pos, "an option is one line: state: score ?condition")
                return null
            }
            val name = entry.key.value
            if (!NAME.matches(name)) {
                wrong(entry.key.pos, "not a state name: $name")
                return null
            }
            val value = entry.value as? ScalarNode
            if (value == null) {
                wrong(entry.value.pos, "an option is one line: state: score ?condition")
                return null
            }
            val line = ActionLine(value.value, value.pos)
            val start = line.skipSpaces(0)
            val question = line.text.indexOf('?', start)
            val scoreText =
                if (question <
                    0
                ) {
                    line.text.substring(start).trim()
                } else {
                    line.text.substring(start, question).trim()
                }
            val score = actions.formula(scoreText, line.at(start)) ?: return null
            val condition =
                if (question < 0) {
                    null
                } else {
                    val from = line.skipSpaces(question + 1)
                    if (from == line.text.length) {
                        wrong(line.at(question), "empty condition")
                        return null
                    }
                    actions.condition(line.text.substring(from), line.at(from)) ?: return null
                }
            val path = "$siblingParent/$name"
            refs += Ref(path, entry.key.pos, region)
            return Option(path, score, condition, value.pos)
        }

        // ---- vars and triggers ----

        private fun vars(node: RawNode?): Map<String, VarDecl> {
            if (node == null) return emptyMap()
            val map = node as? MapNode
            if (map == null) {
                wrong(node.pos, "vars is a map of names")
                return emptyMap()
            }
            val result = LinkedHashMap<String, VarDecl>()
            map.entries.forEach { (name, entry) ->
                val decl = entry.value as? MapNode
                if (decl == null || !NAME.matches(name)) {
                    wrong(entry.value.pos, "a var is a map with a type")
                    return@forEach
                }
                checkKeys(decl, VAR_KEYS, "var $name")
                val typeNode = decl["type"]
                val typeName = (typeNode as? ScalarNode)?.value
                val type = VarType.entries.firstOrNull { it.name.equals(typeName, ignoreCase = true) }
                if (type == null) {
                    wrong(
                        typeNode?.pos ?: decl.pos,
                        "a var type is one of ${VarType.entries.joinToString { it.name.lowercase() }}",
                    )
                    return@forEach
                }
                val initial = decl["initial"]?.let { initial(it, type) }
                val decay =
                    decl["decay"]?.let {
                        if (type != VarType.INT && type != VarType.DOUBLE) {
                            wrong(it.pos, "decay works on int and double")
                        }
                        values.rate(it)
                    }
                val ttl = decl["ttl"]?.let { values.duration(it) }
                result[name] = VarDecl(name, type, initial, decay, ttl, entry.key.pos)
            }
            return result
        }

        private fun initial(
            node: RawNode,
            type: VarType,
        ): Any? {
            val scalar =
                (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }
                    ?: return wrong(node.pos, "a var has a single initial value")
            return when (type) {
                VarType.INT -> scalar.value.toLongOrNull() ?: wrong(node.pos, "expected a whole number")
                VarType.DOUBLE -> readNumber(scalar.value) ?: wrong(node.pos, "expected a number")
                VarType.BOOL -> scalar.value.toBooleanStrictOrNull() ?: wrong(node.pos, "expected true or false")
                VarType.STRING -> scalar.value
                VarType.DURATION -> values.duration(node)
                VarType.LOCATION, VarType.ENTITY -> scalar.value
            }
        }

        private fun reactions(node: RawNode?): List<Reaction> {
            if (node == null) return emptyList()
            val items = (node as? ListNode)?.items ?: listOf(node)
            return items.mapNotNull { item ->
                val map = item as? MapNode
                if (map == null) {
                    wrong(item.pos, "a trigger is a map")
                    return@mapNotNull null
                }
                checkKeys(map, REACTION_KEYS, "trigger")
                val eventNode = map["on"]
                if (eventNode == null) {
                    diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing \"on\"", map.pos)
                    return@mapNotNull null
                }
                val event = actions.event(eventNode) ?: return@mapNotNull null
                val guard =
                    map["if"]?.let {
                        val text = textOf(it)
                        if (text == null) {
                            wrong(it.pos, "a condition is a text")
                        } else {
                            actions.condition(text, it.pos)
                        }
                    }
                val doNode = map["do"]
                if (doNode == null) {
                    diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing \"do\"", map.pos)
                    return@mapNotNull null
                }
                Reaction(event, guard, actions.actions(doNode), map.pos)
            }
        }

        // ---- the sugar of a species (R-BHV-22) ----

        private fun sugar(
            root: MapNode,
            regions: List<Region>,
        ): List<Region> {
            var result = regions
            root["emotions"]?.let { result = emotions(it, result) }
            root["idle_variants"]?.let { result = idleVariants(it, result) }
            return result
        }

        private fun emotions(
            node: RawNode,
            regions: List<Region>,
        ): List<Region> {
            val map = node as? MapNode
            if (map == null) {
                wrong(node.pos, "emotions is a map of event to a mood state")
                return regions
            }
            val mood = regions.firstOrNull { it.name == "mood" }
            if (mood == null) {
                wrong(node.pos, "emotions needs the mood region")
                return regions
            }
            val added = ArrayList<Transition>()
            map.entries.forEach { (name, entry) ->
                val targetName = (entry.value as? ScalarNode)?.value
                val target = targetName?.let { mood.states.firstOrNull { state -> state.name == it } }
                when {
                    targetName == null -> {
                        wrong(entry.value.pos, "an emotion is a state name")
                    }

                    target == null -> {
                        diagnostics +=
                            Diagnostic(
                                DiagnosticCode.UNKNOWN_TARGET,
                                "there is no mood state \"${shorten(targetName)}\"",
                                entry.value.pos,
                                closest(targetName, mood.states.map { it.name })?.let { "did you mean \"$it\"?" },
                            )
                    }

                    else -> {
                        val event = actions.event(ScalarNode(name, ScalarType.STRING, entry.key.pos))
                        if (event != null) {
                            refs += Ref(target.path, entry.value.pos, "mood")
                            added +=
                                Transition(
                                    Trigger.On(event),
                                    target.path,
                                    false,
                                    null,
                                    null,
                                    0,
                                    emptyList(),
                                    entry.value.pos,
                                )
                        }
                    }
                }
            }
            if (added.isEmpty()) return regions
            return regions.map {
                if (it === mood) Region(it.name, it.states, it.initial, it.transitions + added, it.interrupts) else it
            }
        }

        private fun idleVariants(
            node: RawNode,
            regions: List<Region>,
        ): List<Region> {
            val activity = regions.firstOrNull { it.name == "activity" }
            if (activity == null) {
                wrong(node.pos, "idle_variants needs the activity region")
                return regions
            }
            val names =
                when (node) {
                    is ListNode -> {
                        node.items.mapNotNull { (it as? ScalarNode)?.value }
                    }

                    is ScalarNode -> {
                        listOf(node.value)
                    }

                    else -> {
                        wrong(node.pos, "idle_variants is a list of animations")
                        return regions
                    }
                }
            val index = activity.states.indexOfFirst { it.name == "idle" }
            if (index < 0) {
                wrong(node.pos, "idle_variants needs an activity/idle state")
                return regions
            }
            val states = activity.states.toMutableList()
            states[index] = states[index].copy(animationVariants = names)
            return regions.map {
                if (it === activity) {
                    Region(
                        it.name,
                        states,
                        states.firstOrNull { state ->
                            state.name == it.initial.name
                        } ?: it.initial,
                        it.transitions,
                        it.interrupts,
                    )
                } else {
                    it
                }
            }
        }

        // ---- checks ----

        private fun index(regions: List<Region>) {
            all.clear()

            fun add(state: State) {
                all[state.path] = state
                state.children.forEach(::add)
            }
            regions.forEach { it.states.forEach(::add) }
        }

        private fun checkRefs() {
            refs.distinctBy { Triple(it.path, it.at, it.region) }.forEach { ref ->
                if (ref.path !in all) {
                    val known = all.keys.filter { it.startsWith("${ref.region}/") }
                    val hint = closest(ref.path.substringAfterLast('/'), known.map { it.substringAfterLast('/') })
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.UNKNOWN_TARGET,
                            "there is no state \"${shorten(ref.path)}\"",
                            ref.at,
                            hint?.let { "did you mean \"$it\"?" },
                        )
                }
            }
        }

        // `goto` and `cooldown` name a state by its path, `var` a declared variable.
        private fun checkActions(
            regions: List<Region>,
            triggers: List<Reaction>,
            vars: Map<String, VarDecl>,
        ) {
            val lists = ArrayList<List<Action>>()
            val transitions = ArrayList<Transition>()
            regions.forEach { transitions += it.transitions + it.interrupts }
            all.values.forEach { state ->
                transitions += state.transitions + state.interrupts
                lists += state.onEnter
                lists += state.onExit
                state.onTick.forEach { lists += it.actions }
            }
            transitions.forEach { lists += it.actions }
            triggers.forEach { lists += it.actions }

            fun check(action: Action) {
                action.branches.forEach { it.actions.forEach(::check) }
                action.otherwise.forEach(::check)
                val args = action.mechanic.args
                val at = action.mechanic.source
                when (action.mechanic.name) {
                    "goto", "cooldown" -> {
                        val path = args["state"] as? String ?: return
                        if (path !in all) {
                            diagnostics +=
                                Diagnostic(
                                    DiagnosticCode.UNKNOWN_TARGET,
                                    "there is no state \"${shorten(path)}\"",
                                    at,
                                    closest(path, all.keys)?.let { "did you mean \"$it\"?" },
                                )
                        }
                    }

                    "var" -> {
                        val name = args["name"] as? String ?: return
                        if (name !in vars) wrong(at, "there is no variable \"${shorten(name)}\"")
                    }
                }
            }
            lists.forEach { it.forEach(::check) }
        }

        private fun checkAnimations() {
            val known = animations ?: return
            all.values.forEach { state ->
                val names = listOfNotNull(state.animation, state.enterAnim, state.exitAnim) + state.animationVariants
                names.forEach { name ->
                    if (name !in known) {
                        diagnostics +=
                            Diagnostic(
                                DiagnosticCode.MISSING_ANIMATION,
                                "the model has no animation \"$name\"",
                                state.source,
                            )
                    }
                }
            }
        }

        // The states of `mood` are entered by the leading emotion, not by a transition (R-EMO-02): no edge shows them.
        private fun checkReachable(region: Region) {
            if (region.name == MOOD_REGION) return
            val seen = HashSet<String>()
            // The parents of a visited state are active too, though their own initial state is not entered.
            val around = HashSet<String>()
            val queue = ArrayDeque<State>()

            fun visit(state: State) {
                if (seen.add(state.path)) queue.add(state)
                generateSequence(state.parentPath) { all[it]?.parentPath }.forEach(around::add)
            }
            visit(region.initial)
            while (queue.isNotEmpty()) {
                val state = queue.removeFirst()
                state.initial?.let(::visit)
                edges(state, region).forEach { path -> all[path]?.let(::visit) }
            }

            fun walk(
                state: State,
                parentReachable: Boolean,
            ) {
                val reachable = state.path in seen || state.path in around
                if (!reachable && parentReachable) {
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.UNREACHABLE_STATE,
                            "the state ${state.path} is unreachable",
                            state.source,
                        )
                }
                state.children.forEach { walk(it, reachable) }
            }
            region.states.forEach { walk(it, true) }
        }

        private fun edges(
            state: State,
            region: Region,
        ): List<String> {
            val result = ArrayList<String>()
            result += targets(state.transitions, state.interrupts, state.choose)
            var parent = state.parentPath
            while (parent != null && parent != region.name) {
                val ancestor = all[parent] ?: break
                result += targets(ancestor.transitions, ancestor.interrupts, ancestor.choose)
                parent = ancestor.parentPath
            }
            result += targets(region.transitions, region.interrupts, null)
            return result
        }

        private fun targets(
            transitions: List<Transition>,
            interrupts: List<Transition>,
            choose: Choose?,
        ): List<String> =
            transitions.map { it.target } + interrupts.map { it.target } + choose?.options.orEmpty().map { it.target }

        private fun checkDeadEnds(region: Region) {
            if (region.name == MOOD_REGION) return

            fun walk(state: State) {
                if (isDeadEnd(state, region)) {
                    diagnostics +=
                        Diagnostic(DiagnosticCode.DEAD_END, "the state ${state.path} has no way out", state.source)
                }
                state.children.forEach(::walk)
            }
            region.states.forEach(::walk)
        }

        private fun isDeadEnd(
            state: State,
            region: Region,
        ): Boolean {
            if (state.children.isNotEmpty() || state.final || state.abstract) return false
            return !hasExit(state, region)
        }

        private fun hasExit(
            state: State,
            region: Region,
        ): Boolean {
            if (state.transitions.isNotEmpty() || state.interrupts.isNotEmpty() || state.choose != null) return true
            // `max_time` forces the state out (R-BHV-10).
            if (state.maxTime != null) return true
            var parent = state.parentPath
            while (parent != null && parent != region.name) {
                val ancestor = all[parent] ?: break
                if (ancestor.transitions.isNotEmpty() || ancestor.interrupts.isNotEmpty() ||
                    ancestor.choose != null
                ) {
                    return true
                }
                parent = ancestor.parentPath
            }
            return region.transitions.isNotEmpty() || region.interrupts.isNotEmpty()
        }

        private fun checkCycle(region: Region) {
            val nodes = ArrayList<State>()

            fun collect(state: State) {
                nodes += state
                state.children.forEach(::collect)
            }
            region.states.forEach(::collect)
            val edges = HashMap<String, List<Transition>>()
            nodes.forEach { state ->
                val completed = completes(state)
                val list = ArrayList<Transition>()
                list += state.transitions.filter { it.instant(completed) }
                list += state.interrupts.filter { it.instant(completed) }
                var parent = state.parentPath
                while (parent != null && parent != region.name) {
                    val ancestor = all[parent] ?: break
                    list += ancestor.transitions.filter { it.instant(completed) }
                    list += ancestor.interrupts.filter { it.instant(completed) }
                    parent = ancestor.parentPath
                }
                list += region.transitions.filter { it.instant(completed) }
                list += region.interrupts.filter { it.instant(completed) }
                edges[state.path] = list
            }
            val color = HashMap<String, Int>()
            edges.keys.forEach { start ->
                if (color[start] != null) return@forEach
                color[start] = 1
                val stack = ArrayDeque<Frame>()
                stack.addLast(Frame(start, edges[start].orEmpty().iterator()))
                while (stack.isNotEmpty()) {
                    val frame = stack.last()
                    if (!frame.edges.hasNext()) {
                        color[frame.node] = 2
                        stack.removeLast()
                        continue
                    }
                    val edge = frame.edges.next()
                    val target = edge.target
                    if (target !in edges) continue
                    if (color[target] == 1) {
                        val cycle = stack.map { it.node }.dropWhile { it != target } + target
                        diagnostics +=
                            Diagnostic(
                                DiagnosticCode.INSTANT_CYCLE,
                                "instant cycle: ${cycle.joinToString(" -> ")}",
                                edge.source,
                            )
                        return
                    }
                    // Null is a node not visited yet; two is a node whose search is over.
                    if (color[target] == null) {
                        color[target] = 1
                        stack.addLast(Frame(target, edges[target].orEmpty().iterator()))
                    }
                }
            }
        }

        private fun completes(state: State): Boolean = state.final || state.children.any(::completes)

        private fun Transition.instant(completed: Boolean): Boolean =
            guard == null &&
                chance == null &&
                when (val found = trigger) {
                    Trigger.Done -> completed
                    is Trigger.After -> found.ticks.from == Ticks(0) && found.ticks.to == Ticks(0)
                    else -> false
                }

        // ---- small readers ----

        private fun checkKeys(
            map: MapNode,
            known: Set<String>,
            what: String,
            extra: (String) -> Boolean = { false },
        ) {
            map.entries.forEach { (key, entry) ->
                if (key !in known && !extra(key)) {
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.UNKNOWN_KEY,
                            "unknown key \"${shorten(key)}\" in $what",
                            entry.key.pos,
                            closest(key, known)?.let { "did you mean \"$it\"?" },
                        )
                }
            }
        }

        private fun onTick(node: MapNode): List<TickActions> =
            node.entries.entries
                .filter { (key, _) -> key == "on_tick" || key.startsWith("on_tick{") }
                .mapNotNull { (key, entry) ->
                    val line = ActionLine(key, entry.key.pos)
                    val args =
                        if ("on_tick".length < line.text.length && line.text["on_tick".length] == '{') {
                            val open = "on_tick".length
                            val close = line.closing(open)
                            if (close == null) {
                                return@mapNotNull wrong(line.at(open), "unbalanced {")
                            }
                            line.arguments(open + 1, close - 1) { at, message -> wrong(at, message) }
                                ?: return@mapNotNull null
                        } else {
                            emptyList()
                        }
                    val every = args.firstOrNull { it.name == "every" }
                    if (every == null) {
                        diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing \"every\"", entry.key.pos)
                        return@mapNotNull null
                    }
                    TickActions(actions.duration(every.value) ?: return@mapNotNull null, actions.actions(entry.value))
                }

        private fun textOf(node: RawNode?): String? {
            if (node == null) return null
            val scalar = node as? ScalarNode
            if (scalar == null || scalar.type == ScalarType.NULL) {
                wrong(node.pos, "expected a single value")
                return null
            }
            return scalar.value
        }

        private fun flag(node: RawNode?): Boolean {
            if (node == null) return false
            val scalar = node as? ScalarNode
            if (scalar == null || scalar.type != ScalarType.BOOL) {
                wrong(node.pos, "expected true or false")
                return false
            }
            return scalar.value.toBoolean()
        }

        private fun history(node: RawNode?): History? {
            if (node == null) return null
            val scalar = node as? ScalarNode
            if (scalar == null || scalar.type == ScalarType.NULL) {
                wrong(node.pos, "history is shallow or deep")
                return null
            }
            return when (scalar.value) {
                "shallow" -> {
                    History.SHALLOW
                }

                "deep" -> {
                    History.DEEP
                }

                else -> {
                    wrong(node.pos, "history is shallow or deep")
                    null
                }
            }
        }

        private fun tagNames(node: RawNode?): Set<String> = names(node).map { it.removePrefix("#") }.toSet()

        private fun names(node: RawNode?): Set<String> {
            if (node == null) return emptySet()
            val items = (node as? ListNode)?.items ?: listOf(node)
            return items.mapNotNull { textOf(it) }.toSet()
        }

        private fun whole(node: RawNode): Int? =
            (node as? ScalarNode)?.value?.toIntOrNull() ?: wrong(node.pos, "expected a whole number")

        private fun number(node: RawNode): Double? =
            (node as? ScalarNode)?.let { readNumber(it.value) } ?: wrong(node.pos, "expected a number")

        private fun wrong(
            at: SourcePos,
            message: String,
        ): Nothing? {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, at)
            return null
        }
    }
}

/** One node of the iterative cycle search. */
private class Frame(
    val node: String,
    val edges: Iterator<Transition>,
)
