package dev.roxandi.manimals.modules.rp.domain

import java.util.UUID
import kotlin.math.abs

internal class Memories {
    val scores = linkedMapOf<UUID, Double>()
    val until = mutableMapOf<UUID, Long>()
    val scars = mutableSetOf<String>()

    fun change(
        player: UUID,
        delta: Double,
        limit: Int,
    ) {
        scores[player] = ((scores[player] ?: 0.0) + delta).coerceIn(-1.0, 1.0)
        while (scores.size > limit) scores.remove(scores.minBy { abs(it.value) }.key)
    }

    fun reserve(
        player: UUID,
        now: Long,
        cooldown: Long,
    ): Boolean {
        until.values.removeIf { it <= now }
        return until.putIfAbsent(player, now + cooldown) == null
    }
}

internal fun scar(
    damage: Double,
    minimum: Double,
    chance: Double,
    roll: Double,
): Boolean = damage >= minimum && roll < chance
