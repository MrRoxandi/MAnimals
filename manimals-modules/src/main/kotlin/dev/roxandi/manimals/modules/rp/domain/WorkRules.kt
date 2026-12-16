package dev.roxandi.manimals.modules.rp.domain

internal enum class Profession(
    vararg val gestures: String,
) {
    GROOM("brush", "leash"),
    VET("treat"),
    BREEDER("pet", "carry"),
    SMITH("shoe"),
    SADDLER("harness"),
    BUTCHER("carry"),
    LEATHERWORKER("harness"),
    TRAINER("train"),
}

internal fun bonus(
    gesture: String,
    rates: Map<Profession, Double>,
    permitted: (String) -> Boolean,
): Double =
    rates.entries
        .filter { (role, _) -> gesture in role.gestures && permitted("manimals.profession.${role.name.lowercase()}") }
        .maxOfOrNull { it.value } ?: 1.0

/** Follow the local leads from a player, never guessing a branch or looping on a malformed chain. */
internal fun <T : Any> tail(
    start: T,
    holders: Map<T, T>,
): T? {
    val followers = holders.keys.groupBy { holders.getValue(it) }
    val seen = mutableSetOf<T>()
    var current = start
    while (seen.add(current)) {
        val next = followers[current] ?: return current
        current = next.singleOrNull() ?: return null
    }
    return null
}
