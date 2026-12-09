package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.behavior.BehaviorRig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val SPECIES =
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

class CoreControlTest {
    @Test
    @Tag("R-NEED-02")
    fun `a module changes the needs and the weight of a loaded animal inside their bounds`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = CoreControl(rig.binder, rig.behaviors) { }

            control.setNeeds(animal, mapOf(NamespacedId.of("hunger") to 140.0))
            assertEquals(100.0, control.needs(animal).getValue(NamespacedId.of("hunger")))
            control.setNeeds(animal, mapOf(NamespacedId.of("hunger") to -5.0))
            assertEquals(0.0, control.needs(animal).getValue(NamespacedId.of("hunger")))

            control.setWeight(animal, 1.5)
            assertEquals(1.0, control.weight(animal))
            control.setWeight(animal, -1.0)
            assertEquals(0.0, control.weight(animal))
            assertEquals(0.0, rig.binder.get(body)?.weight)
        }
    }

    @Test
    @Tag("R-BHV-06")
    fun `a module sends an event to the behavior of the animal`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            CoreControl(rig.binder, rig.behaviors) { }.emit(animal, "need_low", mapOf("need" to "hunger"))
            val brain = checkNotNull(rig.behaviors.brain(body))
            val events = generateSequence { brain.inbox.poll() }.toList()
            val event = events.last { it.name == "need_low" }
            assertEquals("need_low", event.name)
            assertEquals("hunger", event.args["need"])
        }
    }

    @Test
    @Tag("R-NEED-03")
    fun `damage goes to the body and it hurts`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = CoreControl(rig.binder, rig.behaviors) { }
            val before = body.health
            control.damage(animal, 1.0, "starvation")
            assertEquals(before - 1.0, body.health, 1e-9)
            // No damage to an animal that is not loaded any more and no damage of zero.
            val other = animal.copy(id = java.util.UUID.randomUUID())
            control.damage(other, 1.0, "starvation")
            control.damage(animal, 0.0, "starvation")
            control.damage(animal, -1.0, "starvation")
            assertEquals(before - 1.0, body.health, 1e-9)
            control.emit(other, "need_low", emptyMap())
        }
    }
}
