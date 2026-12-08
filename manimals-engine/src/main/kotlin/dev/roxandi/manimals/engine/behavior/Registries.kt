package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.SectionType

/**
 * A word of Behavior DSL: a mechanic, a targeter, an event or a Kotlin state. [args] is the schema of its arguments
 * (R-CFG-10); [plugin] owns it: without that plugin the word is off (R-CFG-11).
 */
data class BehaviorWord(
    val id: String,
    val args: SectionType = SectionType(emptyMap()),
    val plugin: String? = null,
)

/** The words of one kind. The core fills the registries before any content is compiled. */
interface BehaviorWords {
    fun find(id: String): BehaviorWord?

    val ids: Set<String>

    /** True for a word that needs a plugin which is not installed (R-CFG-11). */
    fun missing(plugin: String?): Boolean

    fun available(word: BehaviorWord): Boolean = !missing(word.plugin)
}

/** The registry the core fills; a test can give its own [BehaviorWords] instead. */
class BehaviorWordRegistry(
    private val hasPlugin: (String) -> Boolean,
) : BehaviorWords {
    private val words = LinkedHashMap<String, BehaviorWord>()

    fun register(word: BehaviorWord) {
        require(word.id !in words) { "word ${word.id} is registered twice" }
        words[word.id] = word
    }

    override fun find(id: String): BehaviorWord? = words[id]

    override val ids: Set<String> get() = words.keys

    override fun missing(plugin: String?): Boolean = plugin != null && !hasPlugin(plugin)
}

/** The registries of Behavior DSL. Without [goals] the `goal:` of a state is not checked. */
class BehaviorRegistries(
    val mechanics: BehaviorWords,
    val targeters: BehaviorWords,
    val events: BehaviorWords,
    val states: BehaviorWords,
    val goals: BehaviorWords? = null,
)
