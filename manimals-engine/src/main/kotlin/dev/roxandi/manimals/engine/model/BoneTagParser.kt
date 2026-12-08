package dev.roxandi.manimals.engine.model

/** The size a `cos#` bone asks of a universal item. */
public enum class BoneSize {
    SMALL,
    MEDIUM,
    LARGE,
}

/** What the name of a bone says: `<type>#<name>[@<size>]`, or nothing for an ordinary part of the model. */
public sealed interface ParsedBone {
    /** A bone without a tag. */
    public data object Plain : ParsedBone

    /** A tagged bone. The [name] of a `part` is `<slot>/<variant>`. */
    public data class Tagged(
        public val type: String,
        public val name: String,
        public val size: BoneSize? = null,
    ) : ParsedBone

    /** A bone with a `#` that does not follow the syntax; it is drawn like a plain one. */
    public data class Invalid(
        public val reason: String,
    ) : ParsedBone
}

/** All bones of one model: the tags by bone name and what is wrong with the names. */
public data class BoneNames(
    public val tags: Map<String, ParsedBone.Tagged>,
    public val problems: List<String>,
)

/** Reads the tags in bone names. Names are case sensitive. */
public object BoneTagParser {
    private const val PART = "part"

    private val types = setOf("cos", PART, "seat", "fx", "lead", "harness", "hit", "hide", "scar")

    private val partName = Regex("[^/]+/[^/]+")

    public fun parse(bone: String): ParsedBone {
        if ('#' !in bone) return ParsedBone.Plain
        val type = bone.substringBefore('#')
        val rest = bone.substringAfter('#')
        val name = rest.substringBefore('@')
        val suffix = if ('@' in rest) rest.substringAfter('@') else null
        val size = BoneSize.entries.firstOrNull { it.name.lowercase() == suffix }
        return when {
            type !in types -> ParsedBone.Invalid("unknown tag type '$type'")
            name.isEmpty() || '#' in name -> ParsedBone.Invalid("the tag needs one name after '#'")
            type == PART && !partName.matches(name) -> ParsedBone.Invalid("a part is part#<slot>/<variant>")
            suffix != null && size == null -> ParsedBone.Invalid("the size is small, medium or large")
            else -> ParsedBone.Tagged(type, name, size)
        }
    }

    /** Parses [bones]; a name that occurs twice is a problem too. */
    public fun parseAll(bones: List<String>): BoneNames {
        val tags = LinkedHashMap<String, ParsedBone.Tagged>()
        val problems = mutableListOf<String>()
        bones.groupingBy { it }.eachCount().forEach { (bone, count) ->
            if (count > 1) problems += "$bone: $count bones have this name"
            when (val parsed = parse(bone)) {
                is ParsedBone.Tagged -> tags[bone] = parsed
                is ParsedBone.Invalid -> problems += "$bone: ${parsed.reason}"
                ParsedBone.Plain -> Unit
            }
        }
        return BoneNames(tags, problems)
    }

    /** Whether [bone] is a built-in part, hidden until something puts it on. */
    public fun isPart(bone: String): Boolean = (parse(bone) as? ParsedBone.Tagged)?.type == PART
}
