package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val BEHAVIOR = """
regions:
  activity:
    initial: idle
    states:
      idle: { after: 1h -> idle }
  mood:
    initial: calm
    states: { calm: {}, fear: {}, panic: {} }
triggers:
  - { on: petted, do: [ "emotion{type=fear, add=0.9}" ] }
"""

private const val LONGING = """  - { on: damaged, do: [ "emotion{type=longing, add=1}" ] }
"""

class PersonalityAndEmotionsTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun load(
        behavior: String,
        personality: String,
    ): BehaviorRig =
        BehaviorRig(mutableMapOf("species/horse.yml" to horse(behavior, personality))).also {
            this.rig = it
            it.load()
        }

    @Test
    @Tag("R-EMO-03")
    @Tag("R-EMO-05")
    fun `fear drives the mood region and turns into panic for a coward`() {
        val rig = load(BEHAVIOR, "personality: { bravery: 0.1 }")
        val body = rig.spawn("horse")
        rig.run()
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run(10)

        assertEquals("mood/panic", rig.state(body, "mood"))
        val animal = checkNotNull(rig.binder.get(body))
        assertEquals(0.9, checkNotNull(animal.emotions["fear"]), 1e-9)
    }

    @Test
    @Tag("R-EMO-05")
    fun `a brave animal is afraid but does not panic`() {
        val rig = load(BEHAVIOR, "personality: { bravery: 0.9 }")
        val body = rig.spawn("horse")
        rig.run()
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run(10)

        assertEquals("mood/fear", rig.state(body, "mood"))
    }

    @Test
    fun `a change of emotions does not add to the age of the animal`() {
        val rig = load(BEHAVIOR, "personality: { bravery: 0.9 }")
        val body = rig.spawn("horse")
        rig.run(100)
        val before = checkNotNull(rig.binder.get(body)).loadedTicks

        repeat(3) {
            rig.behaviors.raise(body, BehaviorEvent("petted"))
            rig.run(10)
        }

        assertEquals(before + 30, checkNotNull(rig.binder.get(body)).loadedTicks)
    }

    @Test
    @Tag("R-EMO-02")
    fun `a leading emotion without a mood state leaves the animal calm`() {
        val rig = load(BEHAVIOR.replace("type=fear, add=0.9", "type=fear, add=0.5") + LONGING, "")
        val body = rig.spawn("horse")
        rig.run()
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run(10)
        assertEquals("mood/fear", rig.state(body, "mood"))

        rig.behaviors.raise(body, BehaviorEvent("damaged"))
        rig.run(10)

        assertEquals("mood/calm", rig.state(body, "mood"))
    }

    @Test
    @Tag("R-PERS-04")
    fun `S-03 a cowardly animal keeps away from what a brave one approaches`() {
        val behavior =
            """
            regions:
              activity:
                initial: idle
                states:
                  idle:
                    after: 1h -> idle
                    choose:
                      every: 1t
                      noise: 0
                      inertia: 0
                      options:
                        - approach: 0.8 ?bravery > 0.5
                        - keep_away: 0.2 ?bravery <= 0.5
                  approach: { after: 1h -> idle }
                  keep_away: { after: 1h -> idle }
            """
        assertEquals("activity/keep_away", approached(behavior, "personality: { bravery: 0.1 }"))
        assertEquals("activity/approach", approached(behavior, "personality: { bravery: 0.9 }"))
    }

    private fun approached(
        behavior: String,
        personality: String,
    ): String {
        rig?.close()
        val rig = load(behavior, personality)
        val body = rig.spawn("horse")
        rig.run(5)
        return checkNotNull(rig.state(body, "activity"))
    }

    @Test
    @Tag("R-PERS-04")
    fun `a condition reads the axes of the character`() {
        val behavior =
            """
            regions:
              activity:
                initial: idle
                states:
                  idle: { after: 1h -> idle }
            triggers:
              - on: petted
                if: bravery < 0.5
                do: [ "sound{s=coward}" ]
              - on: petted
                if: bravery >= 0.5
                do: [ "sound{s=brave}" ]
            """
        val rig = load(behavior, "personality: { bravery: 0.1 }")
        val body = rig.spawn("horse")
        rig.run()
        rig.effects.done.clear()
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run()

        assertTrue("sound coward 1.0 1.0" in rig.effects.done, rig.effects.done.toString())
        assertTrue("sound brave 1.0 1.0" !in rig.effects.done, rig.effects.done.toString())
    }

    @Test
    @Tag("R-EXP-02")
    fun `a condition reads the strength of an emotion`() {
        val behavior =
            """
            regions:
              activity:
                initial: idle
                states:
                  idle: { after: 1h -> idle }
            triggers:
              - on: petted
                if: emotion(fear) < 0.1
                do: [ "sound{s=calm}" ]
              - on: petted
                if: emotion(fear) > 0.4
                do: [ "sound{s=afraid}" ]
              - on: petted
                do: [ "emotion{type=fear, add=0.6}" ]
            """
        val rig = load(behavior, "personality: { bravery: 0.9 }")
        val body = rig.spawn("horse")
        rig.run()
        rig.effects.done.clear()

        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run()
        assertTrue("sound calm 1.0 1.0" in rig.effects.done, rig.effects.done.toString())

        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run()
        assertTrue("sound afraid 1.0 1.0" in rig.effects.done, rig.effects.done.toString())
    }
}
