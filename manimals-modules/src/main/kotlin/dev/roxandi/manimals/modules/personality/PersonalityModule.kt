package dev.roxandi.manimals.modules.personality

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PersonalityAxis
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.engine.emotion.Personality

/**
 * The five standard axes of character (R-PERS-01). The core rolls an axis of this registry for every newborn, so an
 * addon adds an axis by registering its own [PersonalityAxis]. The rules of a character live in the pure helper
 * `engine.emotion.Personality`, which the core and the modules share.
 */
public class PersonalityModule : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("personality")

    override fun onLoad(registries: Registries) {
        Personality.AXES.forEach { axis -> registries.personalityAxes.register(Axis(NamespacedId.of(axis))) }
    }

    private class Axis(
        override val id: NamespacedId,
    ) : PersonalityAxis
}
