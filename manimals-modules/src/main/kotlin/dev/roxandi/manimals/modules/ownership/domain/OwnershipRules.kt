package dev.roxandi.manimals.modules.ownership.domain

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.HomeAnchor
import java.util.UUID

private const val LIMIT_PREFIX = "manimals.limit."

/** The numbers of R-OWN-02, R-OWN-05 and the whistle; the defaults are the ones of `config.yml`. */
internal data class OwnershipRules(
    val defaultLimit: Int = 10,
    val perChunk: Int = 0,
    val flushTicks: Long = 6_000,
    val whistleTrust: Double = 80.0,
    val whistleRange: Double = 128.0,
    val whistleCooldown: Long = 200,
    val nameLength: Int = 32,
)

/** What an animal remembers of who may use it: the rights of other players and its name. */
internal data class OwnershipState(
    val access: Map<UUID, Set<String>> = emptyMap(),
    val name: String? = null,
    val home: HomeAnchor? = null,
)

/** The rights of [names] that exist, in the order of [AccessRights.ALL]. */
internal fun knownRights(names: Collection<String>): Set<String> =
    AccessRights.ALL.filterTo(linkedSetOf()) { right -> names.any { it.equals(right, ignoreCase = true) } }

internal fun OwnershipState.grant(
    player: UUID,
    rights: Set<String>,
): OwnershipState = copy(access = access + (player to ((access[player].orEmpty()) + rights)))

internal fun OwnershipState.revoke(player: UUID): OwnershipState = copy(access = access - player)

/**
 * R-OWN-01: the owner may do everything; any other player needs the right for themselves, or through a member of a
 * group of the owner who has it. Only ask [inFamily] for rights shared by family members.
 */
internal fun allowed(
    owner: UUID?,
    state: OwnershipState,
    player: UUID,
    right: String,
    inFamily: (UUID, UUID) -> Boolean = { _, _ -> false },
): Boolean {
    if (owner == null || owner == player) return true
    val own = state.access[player].orEmpty()
    return right in own || (right in FAMILY_RIGHTS && inFamily(owner, player))
}

/** What a member of a family may do without a personal grant. */
internal val FAMILY_RIGHTS: Set<String> = setOf(AccessRights.FEED, AccessRights.MILK, AccessRights.RIDE)

/** R-OWN-02: the largest `manimals.limit.<n>` of the player, or [default] without one. */
internal fun limitOf(
    permissions: Collection<String>,
    default: Int,
): Int =
    permissions
        .asSequence()
        .filter { it.startsWith(LIMIT_PREFIX) }
        .mapNotNull { it.removePrefix(LIMIT_PREFIX).toIntOrNull() }
        .filter { it >= 0 }
        .maxOrNull() ?: default

/** R-OWN-02: a new animal does not fit when the player has [count] of [limit]. */
internal fun overLimit(
    count: Int,
    limit: Int,
): Boolean = count >= limit

/** R-SIM-09: a chunk with [perChunk] animals takes no more; 0 or less means no limit. */
internal fun chunkFull(
    count: Int,
    perChunk: Int,
): Boolean = perChunk > 0 && count >= perChunk

/** R-OWN-05: the position is written again after [interval] ticks. */
internal fun flushDue(
    last: Long?,
    now: Long,
    interval: Long,
): Boolean = last == null || now - last >= interval

/** A name for the list: trimmed, cut to [max], and null when nothing is left. */
internal fun cleanName(
    text: String?,
    max: Int,
): String? = text?.trim()?.take(max)?.takeIf { it.isNotEmpty() }
