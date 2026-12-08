package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.event.entity.CreatureSpawnEvent
import java.util.UUID
import kotlin.math.roundToLong

// The stream of the seed of an animal that its genes are rolled from.
private const val GENE_STREAM = 0L

/** Spawns animals without parents: every gene is uniform inside the bounds of the species. */
public class CoreSpawner(
    private val species: Species,
    private val codec: IndividualCodec,
    private val random: RandomSource,
    private val log: (String) -> Unit,
) : Spawner {
    public override fun spawn(
        species: NamespacedId,
        location: Location,
        breed: String?,
    ): Individual? {
        val spec = this.species.get(species) ?: return refuse("there is no species $species")
        val body = spec.body
        return when {
            breed != null && breed !in spec.breeds -> refuse("the species $species has no breed $breed")

            // TODO(Q-7): which entity carries a carrier body is not decided yet.
            body !is BodySpec.Vanilla -> refuse("$species has a carrier body, which cannot be spawned yet")

            else -> spawn(roll(spec, breed), checkNotNull(body.type.entityClass), location)
        }
    }

    private fun <T : Entity> spawn(
        individual: Individual,
        type: Class<T>,
        location: Location,
    ): Individual? {
        val entity =
            location.world.spawn(location, type, CreatureSpawnEvent.SpawnReason.CUSTOM) { entity ->
                // A body that despawns would take the animal with it.
                if (entity is LivingEntity) entity.removeWhenFarAway = false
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
        )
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
}
