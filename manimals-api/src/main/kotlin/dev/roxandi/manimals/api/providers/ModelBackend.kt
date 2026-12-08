package dev.roxandi.manimals.api.providers

import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.Color
import org.bukkit.entity.Entity

/** A model of one entity, as the model backend knows it. The handle is opaque to the plugin. */
public interface ModelTracker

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
public interface ModelBackend {
    /** Starts drawing [model] on [entity]; null when the model is missing or the entity cannot carry it. */
    public fun spawnTracker(
        entity: Entity,
        model: NamespacedId,
    ): ModelTracker?

    /** Plays [name] on the tracker; a name the model lacks is ignored. */
    public fun playAnimation(
        tracker: ModelTracker,
        name: String,
        mode: AnimationMode = AnimationMode.LOOP,
    )

    /** Stops the current animation and returns the model to its rest pose. */
    public fun stopAnimation(tracker: ModelTracker)

    /** Tints [bone]; null removes the tint. */
    public fun setTint(
        tracker: ModelTracker,
        bone: String,
        color: Color?,
    )

    /** Shows or hides [bone], for parts that become visible with a saddle or a saddlebag. */
    public fun setPartVisible(
        tracker: ModelTracker,
        bone: String,
        visible: Boolean,
    )

    /** Where [bone] is in the world now, for an item attached by hand or an effect at a bone. */
    public fun boneWorldTransform(
        tracker: ModelTracker,
        bone: String,
    ): ModelTransform

    /** Attaches [model] to [boneTag] with [fit]; a second attach to the same bone replaces the first. */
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

    /** The names of the animations of [model]; empty when the model is missing. */
    public fun listAnimations(model: NamespacedId): Set<String>
}
