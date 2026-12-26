package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.behavior.BehaviorSnapshot
import org.bukkit.persistence.PersistentDataContainer
import java.util.UUID

// Hide dormant mechanics from calculations without discarding the original values in the PDC.
internal fun Individual.activeData(enabled: (String) -> Boolean): Individual {
    val genetics = enabled("genetics")
    val character = enabled("personality")
    val mood = enabled("emotions")
    val needsOn = enabled("needs")
    val biology = genetics && character && mood
    val skinOn = profile.id == "legacy" || enabled("skins")
    if (biology && needsOn && skinOn) return this
    return copy(
        genes = if (genetics) genes else emptyMap(),
        traits = if (genetics) traits else emptySet(),
        personality = if (character) personality else emptyMap(),
        emotions = if (mood) emotions else emptyMap(),
        needs = if (needsOn) needs else emptyMap(),
        weight = if (needsOn || profile.id == "legacy") weight else 1.0,
        skin = skin.takeIf { skinOn },
    )
}

internal fun Individual.fromBrain(
    changed: Individual,
    enabled: (String) -> Boolean,
): Individual =
    copy(
        personality = if (enabled("personality")) changed.personality else personality,
        emotions = if (enabled("emotions")) changed.emotions else emotions,
        emotionsAt = if (enabled("emotions")) changed.emotionsAt else emotionsAt,
        needs = if (enabled("needs")) changed.needs else needs,
        weight = if (enabled("needs")) changed.weight else weight,
    )

/** Everything saved about one animal. */
public data class Individual(
    public override val id: UUID,
    public override val species: NamespacedId,
    public override val breed: String?,
    /** The root of the random streams of this animal. */
    public val seed: Long,
    public override val genes: Map<String, Gene>,
    /** The strength of each axis of character, rolled at birth; an axis that is not saved is 0.5. */
    public override val personality: Map<String, Double> = emptyMap(),
    /** The strength of each emotion, counted from [emotionsAt]. */
    public val emotions: Map<String, Double> = emptyMap(),
    /** The game tick when [emotions] were last changed; the decay of an emotion counts from it. */
    public val emotionsAt: Long = 0,
    /** The satisfaction of each need 0…100, as the needs module last wrote it (R-NEED). */
    public override val needs: Map<NamespacedId, Double> = emptyMap(),
    /** The weight as a share 0…1 of the best weight of the species (R-NEED-03). */
    public override val weight: Double = 1.0,
    /** The data of modules by codec id, as saved; read it with [read]. */
    public val sections: Map<NamespacedId, PersistentDataContainer> = emptyMap(),
    /** The game ticks this animal has spent loaded. */
    public val loadedTicks: Long = 0,
    /** The last simulated game tick covered by the save, null before the first save. */
    public val seenAt: Long? = null,
    /** Where the behavior of the animal was when it was saved, null before it ran one. */
    public val behavior: BehaviorSnapshot? = null,
    /** The reason of a lethal damage before the body dies, or null while the animal is alive (R-HLTH-04). */
    public val deathCause: String? = null,
    /**
     * The life stage of the animal (R-LIFE-01), such as `adult`; null before the core has aged it once, which means
     * the stage the species starts in.
     */
    public override val stage: String? = null,
    /** The game ticks the animal has lived in [stage]. */
    public val stageTicks: Long = 0,
    /** The game day [bonusGiven] belongs to; null before the animal ate a delicacy (R-LIFE-03). */
    public val bonusDay: Long? = null,
    /** The game ticks feeding added to the growth of the animal on [bonusDay] (R-LIFE-03). */
    public val bonusGiven: Long = 0,
    /** The traits of the animal by id (R-GEN-04); empty until one is inherited at birth. */
    public override val traits: Set<String> = emptySet(),
    /** The skin of the animal (R-SKIN-01); null for the plain look of its species. */
    public override val skin: String? = null,
    public override val variant: String? = null,
    public override val profile: AnimalProfile = AnimalProfile.LEGACY,
) : Animal {
    override val livedTicks: Long get() = loadedTicks

    /**
     * This animal with its numbers inside the bounds [spec] has now, which a config change may have narrowed. A gene
     * the species does not have is kept as it is.
     */
    public fun within(spec: CompiledSpecies): Individual {
        fun clamped(
            name: String,
            gene: Gene,
        ): Gene {
            val bounds = spec.genes[name] as? GeneSpec.Range
            return if (gene is Gene.Number && bounds != null) {
                val value = gene.value.coerceIn(bounds.min, bounds.max)
                if (value == gene.value) gene else Gene.Number(value)
            } else {
                gene
            }
        }
        // Most animals are inside the bounds: then nothing is copied.
        var fixed: MutableMap<String, Gene>? = null
        for ((name, gene) in genes) {
            val value = clamped(name, gene)
            if (value !== gene) {
                if (fixed == null) fixed = genes.toMutableMap()
                fixed[name] = value
            }
        }
        return if (fixed == null) this else copy(genes = fixed)
    }
}
