package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val NEEDS_SPECIES =
    """
    body: { type: HORSE, movement: ground }
    needs:
      hunger: { decay: 4/h }
    behavior:
      regions:
        activity:
          initial: idle
          states:
            idle: { after: 1h -> idle }
    """

class NeedValueTest {
    @Test
    @Tag("R-EXP-02")
    fun `need x is how sharp the need is and zero when the animal does not track it`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to NEEDS_SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val brain = checkNotNull(rig.behaviors.brain(body))
            // The world snapshot the expressions read is taken on the first decision.
            rig.run(1)
            assertEquals(0.0, brain.value("need", listOf("hunger")) as Double)

            rig.binder.update(checkNotNull(rig.binder.get(body))) {
                it.copy(needs = mapOf(NamespacedId.of("hunger") to 25.0, NamespacedId.of("dragons", "magic") to 50.0))
            }
            assertEquals(0.75, brain.value("need", listOf("hunger")) as Double)
            assertEquals(0.5, brain.value("need", listOf("dragons:magic")) as Double)
            // A need the animal does not have counts as satisfied; it does not drop the choices that use it.
            assertEquals(0.0, brain.value("need", listOf("thirst")) as Double)
        }
    }

    @Test
    @Tag("R-NEED-02")
    fun `the need mechanic adds to the stored satisfaction inside 0 and 100`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to NEEDS_SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val brain = checkNotNull(rig.behaviors.brain(body))
            rig.binder.update(checkNotNull(rig.binder.get(body))) {
                it.copy(needs = mapOf(NamespacedId.of("hunger") to 50.0))
            }
            brain.addNeed("hunger", 100.0)
            assertEquals(100.0, brain.animal.needs.getValue(NamespacedId.of("hunger")))
            brain.addNeed("hunger", -30.0)
            assertEquals(70.0, brain.animal.needs.getValue(NamespacedId.of("hunger")))
            // A need the species does not track is left alone.
            brain.addNeed("thirst", 5.0)
            assertEquals(setOf(NamespacedId.of("hunger")), brain.animal.needs.keys)
        }
    }
}
