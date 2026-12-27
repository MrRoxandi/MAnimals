package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.engine.model.AnimationPlayer
import dev.roxandi.manimals.engine.model.AnimationResolver
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.manimals.engine.model.BoneTagParser
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

// The random stream of an animal that picks its idle variants.
private const val ANIMATION_STREAM = 2L

/** A model name of a species without a namespace belongs to `manimals`. */
internal fun modelId(name: String): NamespacedId? =
    NamespacedId.parse(if (':' in name) name else "${NamespacedId.DEFAULT_NAMESPACE}:$name")

/**
 * What a body looks like: the model of its species, or the vanilla entity when there is none. Without a backend
 * nothing is touched.
 */
public class Appearance(
    private val backend: () -> ModelBackend?,
    private val settings: () -> AnimationSettings = { AnimationSettings() },
    private val log: (String) -> Unit,
) {
    // The models that were warned about already.
    private val missing = ConcurrentHashMap.newKeySet<String>()
    private val warnedViewers = AtomicReference<Any>()
    internal var access: ModelAccess? = null
    internal val version: Any? get() = access?.version

    /**
     * Draws the model of [look] on [body] and gives what animates it, or null when no model is drawn. [seed] is that
     * of the animal and [now] the game tick; call it on the thread of the entity.
     */
    @Suppress("TooGenericExceptionCaught")
    internal fun draw(
        body: Entity,
        spec: CompiledSpecies,
        look: Look,
        seed: Long,
        now: Long,
    ): Animator? =
        try {
            render(body, spec, look, seed, now)
        } catch (failure: RuntimeException) {
            log("MAnimals: cannot draw ${spec.id} (${look.model}): ${failure.message}")
            strip(body)
            null
        }

    private fun render(
        body: Entity,
        spec: CompiledSpecies,
        look: Look,
        seed: Long,
        now: Long,
    ): Animator? {
        val before = version
        val models = backend()
        val gate = access
        val unavailable = gate != null && (!gate.canDraw(body) || models.missing(look) != null)
        if (models == null || unavailable) {
            strip(body)
            return null
        }
        val name = look.model
        val id = name?.let(::modelId)
        val tracker = id?.let { models.spawnTracker(body, it) }
        if (tracker == null) {
            models.removeTracker(body)
            if (name != null && missing.add(name)) {
                log("MAnimals: there is no model $name for the species ${spec.id}; its animals look vanilla")
            }
        } else {
            missing.remove(name)
            models.setScale(tracker, look.scale)
            models.setTextures(tracker, look.textures?.let(::modelId))
            models
                .listBones(id)
                .filter { BoneTagParser.isPart(it) || it.startsWith("scar#") }
                .forEach { models.setPartVisible(tracker, it, false) }
        }
        val animator =
            tracker?.let {
                val animations = models.listAnimations(checkNotNull(id))
                val player =
                    AnimationPlayer(
                        AnimationResolver(animations.keys, look.animations, look.fallback),
                        animations::get,
                        settings,
                        SeededRandom(seed).stream(ANIMATION_STREAM),
                    )
                Animator(
                    models,
                    it,
                    checkNotNull(id),
                    body,
                    spec.movement,
                    player,
                    settings,
                    now,
                    look.scale,
                    look.pinned,
                    animations,
                )
            }
        if (before === version) showCarrier(body, animator != null)
        return if (before === version) {
            animator
        } else {
            strip(body)
            null
        }
    }

    @Suppress("TooGenericExceptionCaught")
    internal fun refreshViewers(
        tracker: ModelTracker,
        version: Any,
    ): Boolean {
        val gate = access
        val models = gate?.backend ?: return false
        return try {
            models.refreshViewers(tracker) { gate.viewerVersion === version && gate.pack(it) == ModelStatus.READY }
            true
        } catch (failure: RuntimeException) {
            if (warnedViewers.getAndSet(version) !== version) {
                log("MAnimals: cannot refresh model viewers: ${failure.message}")
            }
            false
        }
    }

    internal fun profile(
        body: Entity,
        spec: CompiledSpecies,
        look: Look,
        animator: Animator?,
        seed: Long,
        now: Long,
        emit: (String) -> Unit,
    ): ProfilePlayer? =
        spec.profile?.let {
            val roles = look.playableRoles(animator?.lengths.orEmpty().keys)
            ProfilePlayer(body, spec.movement, it.copy(roles = roles), animator, settings, seed, now, emit)
        }

    /** Takes the model off [body]; call it on the thread of the entity. */
    @Suppress("TooGenericExceptionCaught")
    internal fun strip(body: Entity) {
        showCarrier(body, false)
        try {
            (backend() ?: access?.cleanup)?.removeTracker(body)
        } catch (failure: RuntimeException) {
            log("MAnimals: cannot remove tracker for ${body.uniqueId}: ${failure.message}")
        }
    }

    // TODO(Q-96): the model of an invisible entity is invisible too; the model backend hides a drawn carrier itself.
    private fun showCarrier(
        body: Entity,
        drawn: Boolean,
    ) {
        if (body is LivingEntity && body.isCarrier) {
            body.isInvisible = !drawn
            access?.show(body, drawn)
        }
    }
}
