package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.engine.model.AnimationPlayer
import dev.roxandi.manimals.engine.model.AnimationResolver
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.manimals.engine.model.BoneTagParser
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import java.util.concurrent.ConcurrentHashMap

// The random stream of an animal that picks its idle variants.
private const val ANIMATION_STREAM = 2L

// TODO(Q-91): animals have no stage yet, so the adult model is drawn, or that of the last stage that has one.
internal val CompiledSpecies.drawnModel: String?
    get() = stages.firstOrNull { it.name == "adult" }?.model ?: stages.lastOrNull { it.model != null }?.model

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

    /**
     * Draws the model of [spec] on [body] and gives what animates it, or null when no model is drawn. [seed] is that
     * of the animal and [now] the game tick; call it on the thread of the entity.
     */
    internal fun draw(
        body: Entity,
        spec: CompiledSpecies,
        seed: Long,
        now: Long,
    ): Animator? {
        val models = backend() ?: return null
        val name = spec.drawnModel
        val id = name?.let(::modelId)
        val tracker = id?.let { models.spawnTracker(body, it) }
        if (tracker == null) {
            models.removeTracker(body)
            if (name != null && missing.add(name)) {
                log("MAnimals: there is no model $name for the species ${spec.id}; its animals look vanilla")
            }
        } else {
            missing.remove(name)
            models.listBones(id).filter(BoneTagParser::isPart).forEach { models.setPartVisible(tracker, it, false) }
        }
        showCarrier(body, tracker != null)
        return tracker?.let {
            val animations = models.listAnimations(checkNotNull(id))
            val player =
                AnimationPlayer(
                    AnimationResolver(animations.keys, spec.animations, spec.animationFallback),
                    animations::get,
                    settings,
                    SeededRandom(seed).stream(ANIMATION_STREAM),
                )
            Animator(models, it, body, spec.movement, player, settings, now)
        }
    }

    /** Takes the model off [body]; call it on the thread of the entity. */
    internal fun strip(body: Entity) {
        val models = backend() ?: return
        models.removeTracker(body)
        showCarrier(body, false)
    }

    // TODO(Q-96): the model of an invisible entity is invisible too; the model backend hides a drawn carrier itself.
    private fun showCarrier(
        body: Entity,
        drawn: Boolean,
    ) {
        if (body is LivingEntity && body.isCarrier) body.isInvisible = !drawn
    }
}
