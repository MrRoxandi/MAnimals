package dev.roxandi.manimals.engine.model

private val TAGS = listOf("cos#", "part#", "seat#")

/** The tag bones of [base] that [skin] lacks; a size suffix does not matter. */
fun missingTags(
    base: Collection<String>,
    skin: Collection<String>,
): Set<String> {
    val have = skin.mapTo(hashSetOf()) { it.substringBefore('@') }
    return base
        .filter { bone -> TAGS.any(bone::startsWith) && bone.substringBefore('@') !in have }
        .toSortedSet()
}
