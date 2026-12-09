package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.engine.emotion.MoodSettings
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

/** Spawns animals without parents: every gene is uniform inside the bounds of the species. */
public class CoreSpawner(
    private val species: Species,
    private val codec: IndividualCodec,
    private val random: RandomSource,
    private val settings: () -> MoodSettings = { MoodSettings() },
    private val log: (String) -> Unit,
) : Spawner {
    public override fun spawn(
        species: NamespacedId,
        location: Location,
        breed: String?,
    ): Individual? {
        val spec = this.species.get(species)
        return when {
            spec == null -> refuse("there is no species $species")
            breed != null && breed !in spec.breeds -> refuse("the species $species has no breed $breed")
            else -> spawn(roll(spec, breed), spec.body, bodyClass(spec.body), location)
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
    ): Individual? {
        val entity =
            location.world.spawn(location, type, CreatureSpawnEvent.SpawnReason.CUSTOM) { entity ->
                // A body that despawns would take the animal with it.
                if (entity is LivingEntity) entity.removeWhenFarAway = false
                if (body is BodySpec.Carrier && entity is Mob) dressCarrier(entity, body)
                codec.write(entity.persistentDataContainer, individual)
            }
        // A cancelled spawn leaves an entity that is not in the world.
        return individual.takeIf { entity.isValid }
    }

    private fun refuse(reason: String): Nothing? {
        log("MAnimals: cannot spawn: $reason")
        return null
    }

    private fun roll(
        spec: CompiledSpecies,
        breed: String?,
    ): Individual {
        val seed = random.nextInt(Int.MAX_VALUE).toLong().shl(Int.SIZE_BITS) or random.nextInt(Int.MAX_VALUE).toLong()
        val genes = SeededRandom(seed).stream(GENE_STREAM)
        // TODO(Q-73): a breed mean does not move the uniform roll until genes have a distribution.
        return Individual(
            id = UUID.randomUUID(),
            species = spec.id,
            breed = breed,
            seed = seed,
            genes = spec.genes.mapValues { (_, gene) -> roll(gene, genes) },
        ).withPersonality(spec, settings().personalitySpread)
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
