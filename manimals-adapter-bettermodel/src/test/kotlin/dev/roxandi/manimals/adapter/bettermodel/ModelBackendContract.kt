package dev.roxandi.manimals.adapter.bettermodel

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.testkit.testModels
import org.bukkit.Color
import org.bukkit.entity.Entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

private val QUADRUPED = NamespacedId.of("test_quadruped")
private val BIRD = NamespacedId.of("test_bird")
private val NOTHING = NamespacedId.of("nothing")

/** What every [ModelBackend] does with the synthetic models of the testkit. */
abstract class ModelBackendContract {
    protected abstract val backend: ModelBackend

    protected abstract val entity: Entity

    private val quadruped = testModels.single { it.name == "test_quadruped" }

    @Test
    fun `a model lists its bones and animations, a missing one nothing`() {
        assertEquals(8, backend.listBones(QUADRUPED).size)
        assertEquals(quadruped.animations.associateWith { 20L }, backend.listAnimations(QUADRUPED))
        assertEquals(emptySet<String>(), backend.listBones(NOTHING))
        assertEquals(emptyMap<String, Long>(), backend.listAnimations(NOTHING))
    }

    @Test
    fun `a missing model gives no tracker`() {
        assertNull(backend.spawnTracker(entity, NOTHING))
    }

    @Test
    fun `a tracker answers for its bones until it is removed`() {
        val tracker = checkNotNull(backend.spawnTracker(entity, QUADRUPED))
        assertNotNull(backend.boneWorldTransform(tracker, "seat#rider"))
        assertNull(backend.boneWorldTransform(tracker, "wing"))

        backend.removeTracker(entity)
        assertNull(backend.boneWorldTransform(tracker, "seat#rider"))
        backend.removeTracker(entity)
    }

    @Test
    fun `another model replaces the first`() {
        val first = checkNotNull(backend.spawnTracker(entity, QUADRUPED))
        val second = checkNotNull(backend.spawnTracker(entity, BIRD))

        assertNull(backend.boneWorldTransform(first, "seat#rider"))
        assertNotNull(backend.boneWorldTransform(second, "cos#back@small"))
    }

    @Test
    fun `unknown names are ignored`() {
        val tracker = checkNotNull(backend.spawnTracker(entity, QUADRUPED))
        backend.playAnimation(tracker, "swim", AnimationMode.ONCE)
        backend.stopAnimation(tracker)
        backend.setScale(tracker, 0.5)
        backend.setTint(tracker, "wing", Color.RED)
        backend.setPartVisible(tracker, "wing", false)
        backend.attach(tracker, "cos#head@large", NOTHING, ModelTransform())
        backend.detach(tracker, "wing")
    }
}
