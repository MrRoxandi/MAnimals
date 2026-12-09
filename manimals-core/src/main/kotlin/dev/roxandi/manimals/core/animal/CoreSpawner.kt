package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.engine.emotion.MoodSettings
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.event.entity.CreatureSpawnEvent
import java.util.UUID
import kotlin.math.roundToLong

// The stream of the seed of an animal that its genes are rolled from.
private const val GENE_STREAM = 0L

// The stream for the genes a species got after the spawn; each of them has a stream of its own.
private const val NEW_GENE_STREAM = 1L

/** This animal with the genes of [spec] it does not have yet, rolled from its seed. */
internal fun Individual.withNewGenes(spec: CompiledSpecies): Individual {
    val random = SeededRandom(seed).stream(NEW_GENE_STREAM)
    val rolled =
        spec.genes
            .filterKeys { it !in genes }
            .mapValues { (name, gene) -> roll(gene, random.stream(name.hashCode().toLong())) }
    return copy(genes = genes + rolled)
}

/** One animal placed in the world: its saved data and the body that carries it. */
internal class SpawnedAnimal(
    val animal: Individual,
    val body: Entity,
)

/** Spawns animals without parents: every gene is uniform inside the bounds of the species. */
public class CoreSpawner(
    private val species: Species,
    private val codec: IndividualCodec,
    private val random: RandomSource,
    private val settings: () -> MoodSettings = { MoodSettings() },
    /** The axes of character rolled for a newborn (R-PERS-01). */
    private val axes: () -> Collection<String> = { Personality.AXES },
    /** Called after the body is in the world and its data is written; the core binds the animal here. */
    private val onSpawned: (Entity) -> Unit = {},
    private val log: (String) -> Unit,
) : Spawner {
    public override fun spawn(
        species: NamespacedId,
        location: Location,
        breed: String?,
    ): Individual? = spawn(species, location, breed, emptyMap())

    /**
     * Spawns an animal with [genes] set instead of the rolled numbers; a value the species does not have, an allele
     * gene or a value outside the species bounds is ignored. Call it on the thread of [location].
     */
    public fun spawn(
        species: NamespacedId,
        location: Location,
        breed: String?,
        genes: Map<String, Double>,
    ): Individual? = spawnBody(species, location, breed, genes)?.animal

    /** The same as [spawn] with [genes], keeping the body for the command that reports its entity id. */
    internal fun spawnBody(
        species: NamespacedId,
        location: Location,
        breed: String?,
        genes: Map<String, Double>,
    ): SpawnedAnimal? {
        val spec = this.species.get(species)
        return when {
            spec == null -> refuse("there is no species $species")
            breed != null && breed !in spec.breeds -> refuse("the species $species has no breed $breed")
            else -> spawn(roll(spec, breed, genes), spec.body, bodyClass(spec.body), location)
        }
    }

    private fun bodyClass(body: BodySpec): Class<out Entity> =
        when (body) {
            is BodySpec.Vanilla -> checkNotNull(body.type.entityClass)
            is BodySpec.Carrier -> CARRIER_TYPE
        }

    private fun <T : Entity> spawn(
        individual: Individual,
        body: BodySpec,
        type: Class<T>,
        location: Location,
    ): SpawnedAnimal? {
        // An entity in an unloaded chunk is removed again; the spawn must make the chunk ready first.
        location.chunk.load()
        val entity =
            location.world.spawn(location, type, CreatureSpawnEvent.SpawnReason.CUSTOM) { spawned ->
                // The data must be there before other CreatureSpawnEvent listeners look at the body.
                if (spawned is LivingEntity) spawned.removeWhenFarAway = false
                if (body is BodySpec.Carrier && spawned is Mob) dressCarrier(spawned, body)
                codec.write(spawned.persistentDataContainer, individual)
            }
        // A cancelled spawn leaves a dead entity; a body that joins on the next tick is not dead and is kept.
        if (!entity.isValid && entity.isDead) return null
        if (entity.isValid) onSpawned(entity)
        return SpawnedAnimal(individual, entity)
    }

    private fun refuse(reason: String): Nothing? {
        log("MAnimals: cannot spawn: $reason")
        return null
    }

    private fun roll(
        spec: CompiledSpecies,
        breed: String?,
        genes: Map<String, Double> = emptyMap(),
    ): Individual {
        val seed = random.nextInt(Int.MAX_VALUE).toLong().shl(Int.SIZE_BITS) or random.nextInt(Int.MAX_VALUE).toLong()
        val stream = SeededRandom(seed).stream(GENE_STREAM)
        // TODO(Q-73): a breed mean does not move the uniform roll until genes have a distribution.
        return Individual(
            id = UUID.randomUUID(),
            species = spec.id,
            breed = breed,
            seed = seed,
            genes =
                spec.genes.mapValues { (name, gene) ->
                    val fixed = genes[name]
                    if (fixed != null && gene is GeneSpec.Range && fixed in gene.min..gene.max) {
                        Gene.Number(fixed)
                    } else {
                        roll(gene, stream)
                    }
                },
        ).withPersonality(spec, settings().personalitySpread, axes())
    }
}

private fun roll(
    spec: GeneSpec,
    random: RandomSource,
): Gene =
    when (spec) {
        is GeneSpec.Range -> {
            val value = spec.min + random.nextDouble() * (spec.max - spec.min)
            Gene.Number(if (spec.isDuration) value.roundToLong().toDouble() else value)
        }

        is GeneSpec.Alleles -> {
            Gene.Alleles(
                spec.alleles[random.nextInt(spec.alleles.size)],
                spec.alleles[random.nextInt(spec.alleles.size)],
            )
        }
    }
