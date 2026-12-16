package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimationProfile
import dev.roxandi.manimals.api.ClipMarker
import dev.roxandi.manimals.api.Transition

internal data class Cue(
    val clip: String,
    val blend: Int,
    val once: Boolean = false,
)

/** Progress follows the game clock, including when a resource pack or the whole renderer is absent. */
internal class ClipSequence(
    private val profile: AnimationProfile,
    private val lengths: Map<String, Long> = emptyMap(),
) {
    private var target = ""
    private var started = 0L
    private var current: Cue? = null
    private var bridge: Transition? = null
    private var cursor = 0
    private var phase = 0.0
    private var last = 0L

    private fun transition(to: String): Transition {
        val fromContext = target.substringBefore('.')
        val toContext = to.substringBefore('.')
        val rules = profile.transitions
        return rules["$target -> $to"] ?: rules["* -> $to"] ?: rules["$fromContext -> $toContext"]
            ?: rules["* -> $toContext"] ?: rules["default"] ?: Transition()
    }

    private fun advance(
        now: Long,
        speed: Float,
        emit: (ClipMarker) -> Unit,
    ): Boolean {
        val clip = current?.clip ?: return true
        phase += (now - last) * speed
        last = now
        val length = lengths[clip] ?: 0L
        val boundary = length > 0 && phase >= length
        val markers = profile.markers[clip].orEmpty()

        fun fire() {
            while (cursor < markers.size && markers[cursor].tick <= phase) emit(markers[cursor++])
        }
        fire()
        if (boundary && bridge == null) {
            phase %= length
            cursor = 0
            fire()
        }
        return length <= 0 || boundary
    }

    fun step(
        now: Long,
        role: String,
        speed: Float,
        emit: (ClipMarker) -> Unit,
    ): Cue? {
        val boundary = advance(now, speed, emit)
        val pending = bridge
        val rule = transition(role)
        val finishing = pending != null && !(rule.interrupt && role != target)
        val wait =
            when {
                finishing -> now - started < checkNotNull(pending).duration
                role == target -> true
                else -> rule.sync && !boundary && !rule.interrupt
            }
        if (wait) return null
        bridge = rule.takeIf { !finishing && target.isNotEmpty() && it.clip != null }
        val blend = if (finishing) checkNotNull(pending).blendOut else rule.blendIn
        target = role
        return start(now, Cue(bridge?.clip ?: profile.roles[role] ?: role, blend, bridge != null), emit)
    }

    fun once(
        now: Long,
        clip: String,
        duration: Int,
        emit: (ClipMarker) -> Unit,
    ): Cue {
        target = ""
        bridge = Transition(clip, duration)
        return start(now, Cue(clip, 0, true), emit)
    }

    private fun start(
        now: Long,
        cue: Cue,
        emit: (ClipMarker) -> Unit,
    ): Cue {
        started = now
        last = now
        cursor = 0
        phase = 0.0
        current = cue
        advance(now, 1f, emit)
        return cue
    }
}
