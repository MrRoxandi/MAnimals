package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.behavior.BehaviorSnapshot
import dev.roxandi.manimals.engine.behavior.EnteringSnapshot
import dev.roxandi.manimals.engine.behavior.NodeSnapshot
import dev.roxandi.manimals.engine.behavior.VarSnapshot
import dev.roxandi.manimals.engine.config.Ticks
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataAdapterContext
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

// State paths and variable names may have capitals and `/`, which a key cannot: they are values, never keys.
private fun key(name: String) = NamespacedKey(NamespacedId.DEFAULT_NAMESPACE, name)

private val ID = key("id")
private val REGIONS = key("regions")
private val NAME = key("name")
private val NODES = key("nodes")
private val PATH = key("path")
private val AGO = key("ago")
private val AFTER = key("after")
private val EVERY = key("every")
private val COMMON = key("common")
private val TRANSITION = key("transition")
private val HISTORY = key("history")
private val CHILD = key("child")
private val VARS = key("vars")
private val TTL = key("ttl")
private val CARRY = key("carry")
private val LONG = key("long")
private val NUMBER = key("number")
private val BOOL = key("bool")
private val TEXT = key("text")
private val TICKS = key("ticks")
private val CONDITIONS = key("conditions")

private val CONTAINERS = PersistentDataType.LIST.dataContainers()
private val STRINGS = PersistentDataType.LIST.strings()

/** Writes a [BehaviorSnapshot] into a container of its own and reads it back. */
internal object BehaviorCodec {
    fun write(
        context: PersistentDataAdapterContext,
        snapshot: BehaviorSnapshot,
    ): PersistentDataContainer {
        fun container(fill: PersistentDataContainer.() -> Unit) = context.newPersistentDataContainer().apply(fill)

        val regions =
            snapshot.regions.map { (name, nodes) ->
                container {
                    set(NAME, PersistentDataType.STRING, name)
                    set(NODES, CONTAINERS, nodes.map { node -> container { node(node) } })
                    snapshot.entering[name]?.let { entering ->
                        set(COMMON, PersistentDataType.INTEGER, entering.common)
                        entering.transition?.let { set(TRANSITION, PersistentDataType.STRING, it) }
                    }
                }
            }
        val history =
            snapshot.history.map { (path, child) ->
                container {
                    set(PATH, PersistentDataType.STRING, path)
                    set(CHILD, PersistentDataType.STRING, child)
                }
            }
        val vars =
            snapshot.vars.map { (name, variable) ->
                container {
                    set(NAME, PersistentDataType.STRING, name)
                    value(variable.value)
                    variable.ttlIn?.let { set(TTL, PersistentDataType.LONG, it) }
                    set(CARRY, PersistentDataType.DOUBLE, variable.decayCarry)
                }
            }
        return container {
            set(ID, PersistentDataType.STRING, snapshot.behaviorId)
            set(REGIONS, CONTAINERS, regions)
            set(HISTORY, CONTAINERS, history)
            set(VARS, CONTAINERS, vars)
            set(CONDITIONS, STRINGS, snapshot.conditions.toList())
        }
    }

    fun read(data: PersistentDataContainer): BehaviorSnapshot {
        val regions = data.required(REGIONS, CONTAINERS).associateBy { it.required(NAME, PersistentDataType.STRING) }
        return BehaviorSnapshot(
            behaviorId = data.required(ID, PersistentDataType.STRING),
            regions = regions.mapValues { (_, region) -> region.required(NODES, CONTAINERS).map(::readNode) },
            history =
                data.required(HISTORY, CONTAINERS).associate {
                    it.required(PATH, PersistentDataType.STRING) to it.required(CHILD, PersistentDataType.STRING)
                },
            vars =
                data.required(VARS, CONTAINERS).associate {
                    it.required(NAME, PersistentDataType.STRING) to
                        VarSnapshot(
                            readValue(it),
                            it.get(TTL, PersistentDataType.LONG),
                            it.required(CARRY, PersistentDataType.DOUBLE),
                        )
                },
            conditions = data.required(CONDITIONS, STRINGS).toSet(),
            entering =
                regions
                    .mapNotNull { (name, region) ->
                        region.get(COMMON, PersistentDataType.INTEGER)?.let {
                            name to EnteringSnapshot(it, region.get(TRANSITION, PersistentDataType.STRING))
                        }
                    }.toMap(),
        )
    }

    private fun PersistentDataContainer.node(node: NodeSnapshot) {
        set(PATH, PersistentDataType.STRING, node.path)
        set(AGO, PersistentDataType.LONG, node.enteredAgo)
        set(AFTER, PersistentDataType.LONG_ARRAY, node.afterIn.toLongArray())
        set(EVERY, PersistentDataType.LONG_ARRAY, node.ticksIn.toLongArray())
    }

    private fun readNode(data: PersistentDataContainer) =
        NodeSnapshot(
            data.required(PATH, PersistentDataType.STRING),
            data.required(AGO, PersistentDataType.LONG),
            data.required(AFTER, PersistentDataType.LONG_ARRAY).toList(),
            data.required(EVERY, PersistentDataType.LONG_ARRAY).toList(),
        )

    private fun PersistentDataContainer.value(value: Any?) {
        when (value) {
            is Long -> set(LONG, PersistentDataType.LONG, value)
            is Int -> set(LONG, PersistentDataType.LONG, value.toLong())
            is Number -> set(NUMBER, PersistentDataType.DOUBLE, value.toDouble())
            is Boolean -> set(BOOL, PersistentDataType.BOOLEAN, value)
            is String -> set(TEXT, PersistentDataType.STRING, value)
            is Ticks -> set(TICKS, PersistentDataType.LONG, value.value)
        }
    }

    private fun readValue(data: PersistentDataContainer): Any? =
        data.get(LONG, PersistentDataType.LONG)
            ?: data.get(NUMBER, PersistentDataType.DOUBLE)
            ?: data.get(BOOL, PersistentDataType.BOOLEAN)
            ?: data.get(TEXT, PersistentDataType.STRING)
            ?: data.get(TICKS, PersistentDataType.LONG)?.let(::Ticks)
}
