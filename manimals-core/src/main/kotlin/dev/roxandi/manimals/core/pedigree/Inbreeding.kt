package dev.roxandi.manimals.core.pedigree

import dev.roxandi.manimals.api.Parents
import java.util.UUID

/**
 * Wright's coefficient of inbreeding and the kinship of two animals over a pedigree (R-GEN-03).
 *
 * [pedigree] maps an animal to its parents; an animal that is not a key, or whose parents are both null, has unknown
 * parents and is treated as unrelated to everything. The map is the part of the pedigree within the configured depth,
 * so a parent left out of it counts as unknown.
 */
public object Inbreeding {
    /** The coefficient of a child of [sire] and [dam]; 0 when either is unknown. */
    public fun coefficient(
        sire: UUID?,
        dam: UUID?,
        pedigree: Map<UUID, Parents>,
    ): Double = if (sire == null || dam == null) 0.0 else Kinship(pedigree).between(sire, dam)
}

// The kinship of an animal with itself is half its own, (1 + F) / 2; with another it is the average kinship of the
// younger side with the two parents of the older side, so the walk always goes to the older generation. Two animals
// that are not related either way expand on either side, which gives the same number.
private class Kinship(
    private val pedigree: Map<UUID, Parents>,
) {
    private val memo = HashMap<Pair<UUID, UUID>, Double>()
    private val active = HashSet<Pair<UUID, UUID>>()
    private val ancestors = HashMap<UUID, Set<UUID>>()

    fun between(
        a: UUID,
        b: UUID,
    ): Double {
        val key = if (a <= b) a to b else b to a
        return memo[key] ?: compute(key, a, b)
    }

    private fun compute(
        key: Pair<UUID, UUID>,
        a: UUID,
        b: UUID,
    ): Double {
        // A cycle in stored data cannot hang the lookup; it is treated as unrelated.
        if (!active.add(key)) return 0.0
        val pa = parentsOf(a)
        val pb = parentsOf(b)
        val value =
            when {
                a == b -> HALF * (1.0 + self(a))
                pb != null && isAncestor(a, b) -> HALF * children(pb) { between(a, it) }
                pa != null && isAncestor(b, a) -> HALF * children(pa) { between(it, b) }
                pa != null -> HALF * children(pa) { between(it, b) }
                pb != null -> HALF * children(pb) { between(a, it) }
                else -> 0.0
            }
        active.remove(key)
        memo[key] = value
        return value
    }

    // The inbreeding of [animal] itself, which is the kinship of its parents.
    private fun self(animal: UUID): Double {
        val parents = parentsOf(animal) ?: return 0.0
        val sire = parents.sire
        val dam = parents.dam
        return if (sire == null || dam == null) 0.0 else between(sire, dam)
    }

    private fun children(
        parents: Parents,
        kinship: (UUID) -> Double,
    ): Double = (parents.sire?.let(kinship) ?: 0.0) + (parents.dam?.let(kinship) ?: 0.0)

    // Whether [older] is a known parent, grandparent or higher ancestor of [younger].
    private fun isAncestor(
        older: UUID,
        younger: UUID,
    ): Boolean = older in ancestorsOf(younger)

    private fun ancestorsOf(animal: UUID): Set<UUID> =
        ancestors.getOrPut(animal) {
            val seen = HashSet<UUID>()
            val pending = ArrayDeque<UUID>()
            parentsOf(animal)?.let { parents ->
                parents.sire?.let(pending::add)
                parents.dam?.let(pending::add)
            }
            while (pending.isNotEmpty()) {
                val next = pending.removeFirst()
                if (!seen.add(next)) continue
                parentsOf(next)?.let { parents ->
                    parents.sire?.let(pending::add)
                    parents.dam?.let(pending::add)
                }
            }
            seen
        }

    // Parents with neither side known are the same as unknown parents.
    private fun parentsOf(animal: UUID): Parents? = pedigree[animal]?.takeIf { it.sire != null || it.dam != null }

    private companion object {
        const val HALF = 0.5
    }
}
