package dev.roxandi.manimals.api

/**
 * The id of a registered type, `namespace:path`, such as `manimals:ground` or `truffles:hunting`.
 *
 * The namespace and the path use only `a-z`, `0-9`, `_`, `.` and `-` (the path also `/`). Ids of the game keep their
 * `minecraft:` namespace; a bare path gets [DEFAULT_NAMESPACE]. Use [parse] for text from a config, which may be
 * written by someone else, and [of] for a value that is already two parts.
 */
@JvmInline
public value class NamespacedId private constructor(
    /** The whole id, namespace and path. */
    public val value: String,
) : Comparable<NamespacedId> {
    /** The part before the colon. */
    public val namespace: String get() = value.substringBefore(':')

    /** The part after the colon; it may contain `/` for nested ids. */
    public val path: String get() = value.substringAfter(':')

    override fun compareTo(other: NamespacedId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        /** The namespace of everything that belongs to this plugin. */
        public const val DEFAULT_NAMESPACE: String = "manimals"

        private val NAMESPACE = Regex("[a-z0-9_.-]+")
        private val PATH = Regex("[a-z0-9_./-]+")

        /** The id of [text], or null when it is not a valid namespaced id; never throws. */
        public fun parse(text: String): NamespacedId? {
            val colon = text.indexOf(':')
            if (colon <= 0 || colon == text.lastIndex) return null
            val namespace = text.substring(0, colon)
            val path = text.substring(colon + 1)
            return if (NAMESPACE.matches(namespace) && PATH.matches(path)) NamespacedId(text) else null
        }

        /** The id of [path] in [namespace]; a wrong part is refused. */
        public fun of(
            namespace: String,
            path: String,
        ): NamespacedId {
            require(NAMESPACE.matches(namespace)) { "not a namespace: $namespace" }
            require(PATH.matches(path)) { "not an id path: $path" }
            return NamespacedId("$namespace:$path")
        }

        /** The id of [path] in [DEFAULT_NAMESPACE]. */
        public fun of(path: String): NamespacedId = of(DEFAULT_NAMESPACE, path)
    }
}
