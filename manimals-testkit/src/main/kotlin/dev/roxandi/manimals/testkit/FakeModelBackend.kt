package dev.roxandi.manimals.testkit

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
import org.bukkit.Color
import org.bukkit.entity.Entity
import java.util.UUID

private const val TICKS_PER_SECOND = 20

private class FakeTracker(
    val entity: UUID,
    val model: String,
    val contents: BbmodelContents,
) : ModelTracker

private fun read(model: NamespacedId): BbmodelContents? =
    FakeModelBackend::class.java.getResource("/models/${model.path}.bbmodel")?.let { readBbmodel(it.readText()) }

/**
 * A model backend without a server: the model `x` is the synthetic `models/x.bbmodel`, and every change is written
 * to [journal], such as `play test_bird fly LOOP`.
 */
@Suppress("TooManyFunctions")
class FakeModelBackend : ModelBackend {
    private val trackers = HashMap<UUID, ModelTracker>()

    val journal: MutableList<String> = mutableListOf()

    /** The model drawn on an entity now, or null. */
    val modelOn: (Entity) -> String? = { (trackers[it.uniqueId] as FakeTracker?)?.model }

    // A tracker that was removed or replaced does nothing any more.
    private val live: (ModelTracker) -> FakeTracker? = { tracker ->
        (tracker as FakeTracker).takeIf { trackers[it.entity] === it }
    }

    override fun spawnTracker(
        entity: Entity,
        model: NamespacedId,
    ): ModelTracker? {
        if (modelOn(entity) != model.path) {
            removeTracker(entity)
            read(model)?.let {
                journal += "spawn ${model.path}"
                trackers[entity.uniqueId] = FakeTracker(entity.uniqueId, model.path, it)
            }
        }
        return trackers[entity.uniqueId]
    }

    override fun removeTracker(entity: Entity) {
        modelOn(entity)?.let { journal += "remove $it" }
        trackers.remove(entity.uniqueId)
    }

    override fun playAnimation(
        tracker: ModelTracker,
        name: String,
        mode: AnimationMode,
    ) {
        val live = live(tracker)?.takeIf { name in it.contents.animations } ?: return
        journal += "play ${live.model} $name $mode"
    }

    override fun stopAnimation(tracker: ModelTracker) {
        live(tracker)?.let { journal += "stop ${it.model}" }
    }

    override fun setScale(
        tracker: ModelTracker,
        scale: Double,
    ) {
        live(tracker)?.let { journal += "scale ${it.model} ${"%.3f".format(java.util.Locale.ROOT, scale)}" }
    }

    override fun setTint(
        tracker: ModelTracker,
        bone: String,
        color: Color?,
    ) {
        note(tracker, bone) { "tint $it $bone ${color?.asRGB()}" }
    }

    override fun setPartVisible(
        tracker: ModelTracker,
        bone: String,
        visible: Boolean,
    ) {
        note(tracker, bone) { "visible $it $bone $visible" }
    }

    override fun boneWorldTransform(
        tracker: ModelTracker,
        bone: String,
    ): ModelTransform? = live(tracker)?.takeIf { bone in it.contents.bones }?.let { ModelTransform() }

    override fun attach(
        tracker: ModelTracker,
        boneTag: String,
        model: NamespacedId,
        fit: ModelTransform,
    ) {
        if (read(model) == null) return
        note(tracker, boneTag) { "attach $it $boneTag ${model.path}" }
    }

    override fun detach(
        tracker: ModelTracker,
        boneTag: String,
    ) {
        note(tracker, boneTag) { "detach $it $boneTag" }
    }

    override fun listBones(model: NamespacedId): Set<String> = read(model)?.bones?.toSet().orEmpty()

    override fun listAnimations(model: NamespacedId): Map<String, Long> =
        read(model)?.lengths?.mapValues { (it.value * TICKS_PER_SECOND).toLong() }.orEmpty()

    private val note: (ModelTracker, String, (String) -> String) -> Unit = { tracker, bone, entry ->
        live(tracker)?.takeIf { bone in it.contents.bones }?.let { journal += entry(it.model) }
    }
}
