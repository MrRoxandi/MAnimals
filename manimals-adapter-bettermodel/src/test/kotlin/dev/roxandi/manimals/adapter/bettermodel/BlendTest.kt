package dev.roxandi.manimals.adapter.bettermodel

import kr.toxicity.model.api.animation.AnimationIterator
import kr.toxicity.model.api.animation.AnimationModifier
import kr.toxicity.model.api.animation.AnimationStateHandler
import kr.toxicity.model.api.animation.Timed
import kr.toxicity.model.api.animation.TimedStorage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class BlendTest {
    @Test
    fun `only the selected bone interpolates to a higher priority pose`() {
        val idle = Timed { 1f }
        val turn = Timed { 0.5f }
        val head = AnimationStateHandler(idle) { _, _ -> }
        val feet = AnimationStateHandler(idle) { _, _ -> }

        fun AnimationStateHandler<Timed>.play(
            name: String,
            pose: Timed,
            priority: Int,
        ) {
            val frames = TimedStorage.listOf(listOf(pose, pose))
            addAnimation(
                name,
                AnimationIterator.Type.LOOP.create(frames),
                AnimationModifier
                    .builder()
                    .priority(priority)
                    .start(4)
                    .build(),
            ) {
            }
        }
        listOf(head, feet).forEach {
            it.play("idle", idle, 0)
            repeat(5) { _ -> it.tick() }
        }
        head.play("turn", turn, 1)
        repeat(3) {
            head.tick()
            feet.tick()
        }
        assertSame(idle, feet.afterKeyframe())
        assertSame(idle, head.beforeKeyframe())
        assertSame(turn, head.afterKeyframe())
        assertEquals(0.5f, head.progress(), 0.01f)
        head.stopAnimation("turn")
        head.tick()
        assertSame(idle, head.afterKeyframe())
    }
}
