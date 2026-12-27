package dev.roxandi.manimals.api.providers

import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.Color
import org.bukkit.entity.Entity
import java.util.UUID

/** A model of one entity, as the model backend knows it. The handle is opaque to the plugin. */
public interface ModelTracker

/** A named animation channel. The empty channel is the full-body animation. */
public data class ModelClip(
    public val name: String,
    public val once: Boolean = false,
    public val blend: Int = 0,
    public val priority: Int = 0,
    public val bones: Set<String> = emptySet(),
    public val speed: () -> Float = { 1f },
)

/** How an animation plays: over and over, or once and then the model stays. */
public enum class AnimationMode {
    /** Repeats until another animation starts. */
    LOOP,

    /** Plays once and stops. */
    ONCE,
}

/** A point or a rotation in the model space. */
public data class Vec3(
    public val x: Double,
    public val y: Double,
    public val z: Double,
) {
    public companion object {
        /** The origin, used when a model is placed without an offset. */
        public val ZERO: Vec3 = Vec3(0.0, 0.0, 0.0)
    }
}

/** Where an attached model sits on a bone: a shift, a rotation and a scale. */
public data class ModelTransform(
    public val offset: Vec3 = Vec3.ZERO,
    public val rotation: Vec3 = Vec3.ZERO,
    public val scale: Double = 1.0,
)

/**
 * Draws the bodies of animals: the model of a species, its animations, tint, hidden parts and cosmetic attachments.
 * The adapter for the model plugin implements it; the engine never sees a model.
 */
@Suppress("TooManyFunctions")
public interface ModelBackend {
    /** Whether this generation has a drawable model. A backend can check rendered items directly. */
    public fun hasModel(model: NamespacedId): Boolean = listBones(model).isNotEmpty()

    /** Retry previously skipped viewers of this tracker without restarting its animations. */
    public fun refreshViewers(
        tracker: ModelTracker,
        ready: (UUID) -> Boolean,
    ): Unit = Unit

    public fun channel(
        tracker: ModelTracker,
        layer: String,
        clip: ModelClip?,
    ) {
        if (layer.isNotEmpty()) return
        if (clip == null) {
            stopAnimation(tracker)
        } else {
            playAnimation(tracker, clip.name, if (clip.once) AnimationMode.ONCE else AnimationMode.LOOP)
        }
    }

    /** Tilt the model about its roots, in degrees. */
    public fun tilt(
        tracker: ModelTracker,
        pitch: Double,
        roll: Double,
    ) {}

    /**
     * Draws [model] on [entity] in place of any model drawn on it by this backend before; a model that is drawn
     * already is kept. Null when the model is missing or the entity cannot carry it. Call it, like every method that
     * takes an entity or a tracker, on the thread of the entity.
     */
    public fun spawnTracker(
        entity: Entity,
        model: NamespacedId,
    ): ModelTracker?

    /** Takes the model off [entity], also one that was drawn before a restart; nothing happens without one. */
    public fun removeTracker(entity: Entity)

    /** Replace the visual items on matching bones, or restore the original items for null. */
    public fun setTextures(
        tracker: ModelTracker,
        source: NamespacedId?,
    ) {}

    /** Plays [name] on the tracker; a name the model lacks is ignored. */
    public fun playAnimation(
        tracker: ModelTracker,
        name: String,
        mode: AnimationMode = AnimationMode.LOOP,
    )

    /** Stops the animation started by [playAnimation]. */
    public fun stopAnimation(tracker: ModelTracker)

    /**
     * Draws the model of [tracker] at [scale], 1 being its own size; the growth of an animal makes it grow and shrink
     * (R-LIFE-02). A backend that cannot scale a model ignores it.
     */
    public fun setScale(
        tracker: ModelTracker,
        scale: Double,
    ) {
    }

    /** Tints [bone] and the bones inside it; null removes the tint. */
    public fun setTint(
        tracker: ModelTracker,
        bone: String,
        color: Color?,
    )

    /** Shows or hides [bone] and the bones inside it, for parts that become visible with a saddle or a saddlebag. */
    public fun setPartVisible(
        tracker: ModelTracker,
        bone: String,
        visible: Boolean,
    )

    /**
     * Where [bone] is now, for an item attached by hand or an effect at a bone: the offset is a point in the world,
     * the rotation is that of the bone inside the model, in degrees. Null when there is no such bone.
     */
    public fun boneWorldTransform(
        tracker: ModelTracker,
        bone: String,
    ): ModelTransform?

    /**
     * Draws the first bone of [model] that has cubes in place of the cubes of the bone named [boneTag], moved and
     * scaled by [fit]; a second attach to the same bone replaces the first. The bone needs cubes of its own, and
     * the rotation of [fit] may be ignored.
     */
    public fun attach(
        tracker: ModelTracker,
        boneTag: String,
        model: NamespacedId,
        fit: ModelTransform,
    )

    /** Takes the attachment of [boneTag] off. */
    public fun detach(
        tracker: ModelTracker,
        boneTag: String,
    )

    /** The names of the bones of [model]; empty when the model is missing. */
    public fun listBones(model: NamespacedId): Set<String>

    /**
     * The animations of [model] by name, each with the server ticks one play of it takes; empty when the model is
     * missing.
     */
    public fun listAnimations(model: NamespacedId): Map<String, Long>
}
