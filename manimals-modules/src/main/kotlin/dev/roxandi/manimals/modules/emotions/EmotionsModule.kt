package dev.roxandi.manimals.modules.emotions

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.EmotionType
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries

/** The standard emotions (R-EMO-01). Their decay and the leading one are the rules of `engine.emotion.Emotions`. */
public class EmotionsModule : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("emotions")

    override fun onLoad(registries: Registries) {
        EMOTIONS.forEach { emotion -> registries.emotions.register(Type(NamespacedId.of(emotion))) }
    }

    private class Type(
        override val id: NamespacedId,
    ) : EmotionType

    public companion object {
        /** The emotions the built-in templates use; an addon registers more. */
        public val EMOTIONS: List<String> = listOf("fear", "anger", "joy", "excitement", "longing")
    }
}
