package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.perTick
import dev.roxandi.manimals.engine.time.GameClock
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The typed variables of one animal (R-BHV-16): `decay` moves numbers to zero, `ttl` brings `initial` back. Hidden
 * from the runtime: it only advances them and reads their values.
 */
internal class BehaviorVariables(
    declarations: Map<String, VarDecl>,
    private val clock: GameClock,
    private val warn: (String) -> Unit,
    snapshot: Map<String, VarSnapshot>? = null,
) {
    private class Entry(
        val declaration: VarDecl,
        var value: Any?,
        var expiresAt: Long?,
        var carry: Double,
    )

    private val entries = LinkedHashMap<String, Entry>()
    private var lastTick = clock.tick

    init {
        declarations.forEach { (name, declaration) ->
            entries[name] = entry(declaration, snapshot?.get(name))
        }
    }

    constructor(source: BehaviorVariables) : this(emptyMap(), source.clock, source.warn) {
        lastTick = source.lastTick
        source.entries.forEach { (name, entry) ->
            entries[name] = Entry(entry.declaration, entry.value, entry.expiresAt, entry.carry)
        }
    }

    fun advance() {
        val now = clock.tick
        val elapsed = now - lastTick
        if (elapsed <= 0) return
        lastTick = now
        entries.values.forEach { entry ->
            if (entry.value == null) return@forEach
            decay(entry, elapsed)
            val expiresAt = entry.expiresAt
            if (expiresAt != null && now >= expiresAt) {
                entry.value = entry.declaration.initial
                entry.expiresAt = null
                entry.carry = 0.0
            }
        }
    }

    fun get(name: String): Any? = entries[name]?.value

    /** A value set by the host, `var{…}` of DSL §6. A value of another type is refused, not stored. */
    fun set(
        name: String,
        value: Any?,
    ) {
        val entry = entries[name]
        if (entry == null) {
            warn("there is no variable \"$name\"")
            return
        }
        if (!fits(entry.declaration.type, value)) {
            val type =
                entry.declaration.type.name
                    .lowercase()
            warn("the variable \"$name\" is $type, not ${value?.javaClass?.simpleName}")
            return
        }
        entry.value = value
        entry.carry = 0.0
        entry.expiresAt = entry.declaration.ttl?.let { clock.tick + it.ticks }
    }

    /** `var{name=…, set=…}` or `add=…`: the text is read as the type of the variable. */
    fun change(
        name: String,
        set: String?,
        add: Any?,
    ) {
        val type = entries[name]?.declaration?.type ?: return set(name, set)
        if (set != null) {
            val value = read(type, set)
            if (value == null) warn("""$set is not a value of the variable $name""") else set(name, value)
        }
        val amount = (add as? Number)?.toDouble() ?: return
        val old = get(name) as? Number
        when (type) {
            VarType.INT -> set(name, (old?.toLong() ?: 0) + amount.toLong())
            VarType.DOUBLE -> set(name, (old?.toDouble() ?: 0.0) + amount)
            else -> warn("add works on int and double, not on the variable $name")
        }
    }

    private fun read(
        type: VarType,
        text: String,
    ): Any? =
        when (type) {
            VarType.INT -> text.toLongOrNull()
            VarType.DOUBLE -> text.toDoubleOrNull()?.takeIf(Double::isFinite)
            VarType.BOOL -> text.toBooleanStrictOrNull()
            VarType.DURATION -> ValueParser(ArrayList()).duration(scalar(text))
            VarType.STRING, VarType.LOCATION, VarType.ENTITY -> text
        }

    private fun scalar(text: String) = ScalarNode(text, ScalarType.STRING, SourcePos("var", 1, 1))

    /** The variables of a new graph: those with the same name and type keep their value (R-BHV-21). */
    fun rebind(declarations: Map<String, VarDecl>) {
        val now = clock.tick
        val old = LinkedHashMap(entries)
        entries.clear()
        declarations.forEach { (name, declaration) ->
            val previous = old[name]?.takeIf { it.declaration.type == declaration.type }
            entries[name] =
                if (previous == null) {
                    entry(declaration, null)
                } else {
                    val ttl = declaration.ttl?.ticks
                    Entry(
                        declaration,
                        previous.value,
                        when {
                            previous.expiresAt != null && ttl != null -> now + max(0, previous.expiresAt!! - now)
                            ttl != null -> now + ttl
                            else -> null
                        },
                        previous.carry,
                    )
                }
        }
        lastTick = now
    }

    fun snapshot(): Map<String, VarSnapshot> {
        val now = clock.tick
        return entries.mapValues { (_, entry) ->
            VarSnapshot(
                entry.value,
                entry.expiresAt?.let { max(0, it - now) },
                entry.carry,
            )
        }
    }

    private fun entry(
        declaration: VarDecl,
        snapshot: VarSnapshot?,
    ): Entry {
        val value =
            if (snapshot != null && fits(declaration.type, snapshot.value)) {
                snapshot.value
            } else {
                declaration.initial
            }
        val now = clock.tick
        return Entry(
            declaration,
            value,
            declaration.ttl?.let { snapshot?.ttlIn?.coerceAtLeast(0) ?: it.ticks }?.let { now + it },
            snapshot?.decayCarry ?: 0.0,
        )
    }

    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    private fun decay(
        entry: Entry,
        elapsed: Long,
    ) {
        val rate = entry.declaration.decay ?: return
        val delta = abs(rate.perTick) * elapsed
        if (delta <= 0) return
        when (entry.declaration.type) {
            VarType.DOUBLE -> {
                val value = (entry.value as? Number)?.toDouble() ?: return
                entry.value =
                    when {
                        value > 0 -> max(0.0, value - delta)
                        value < 0 -> min(0.0, value + delta)
                        else -> 0.0
                    }
            }

            VarType.INT -> {
                val value = (entry.value as? Number)?.toLong() ?: return
                val total = entry.carry + delta
                val whole = total.toLong()
                entry.carry = total - whole
                val next =
                    when {
                        value > 0 -> max(0L, value - whole)
                        value < 0 -> min(0L, value + whole)
                        else -> 0L
                    }
                entry.value = next
                if (next == 0L) entry.carry = 0.0
            }

            else -> {
            }
        }
    }

    private fun fits(
        type: VarType,
        value: Any?,
    ): Boolean {
        if (value == null) return true
        return when (type) {
            VarType.INT -> value is Long || value is Int
            VarType.DOUBLE -> value is Number
            VarType.BOOL -> value is Boolean
            VarType.STRING -> value is String
            VarType.DURATION -> value is Ticks
            VarType.LOCATION, VarType.ENTITY -> value is String
        }
    }
}
