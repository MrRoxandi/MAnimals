package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalProfiles
import dev.roxandi.manimals.api.AnimalSpawn
import dev.roxandi.manimals.api.AnimalSpawnFailed
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.SpawnCause
import dev.roxandi.manimals.api.SpawnFailure
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.engine.emotion.MoodSettings
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.engine.random.wildRoll
import org.bukkit.Bukkit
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
    val means = breed?.let(spec.breeds::get)?.geneMeans.orEmpty()
    val rolled =
        spec.genes
            .filterKeys { it !in genes }
            .mapValues { (name, gene) -> roll(gene, means[name], random.stream(name.hashCode().toLong())) }
    return copy(genes = genes + rolled)
}

/** One animal placed in the world: its saved data and the body that carries it. */
internal class SpawnedAnimal(
    val animal: Individual,
    val body: Entity,
    val nativeDespawn: Boolean? = null,
)

/** Spawns animals without parents: every gene falls inside the bounds of the species (R-GEN-06). */
@Suppress("TooManyFunctions")
public class CoreSpawner(
    private val species: Species,
    private val codec: IndividualCodec,
    private val random: RandomSource,
    private val settings: () -> MoodSettings = { MoodSettings() },
    /** The axes of character rolled for a newborn (R-PERS-01). */
    private val axes: () -> Collection<String> = { Personality.AXES },
    /** Called after the body is in the world and its data is written; the core binds the animal here. */
    private val onSpawned: (Entity) -> Unit = {},
    private val profiles: AnimalProfiles? = null,
    private val admitCarrier: (Individual, Location, Entity?) -> Boolean = { _, _, _ -> false },
    private val log: (String) -> Unit,
) : Spawner {
    override fun spawnProfile(
        species: NamespacedId,
        location: Location,
        profile: String,
        breed: String?,
    ): Individual? = spawnBody(species, location, breed, emptyMap(), profile)?.animal

    public override fun spawnOffspring(
        species: NamespacedId,
        location: Location,
        offspring: Offspring,
        breed: String?,
    ): Individual? = spawnOffspringProfile(species, location, offspring, "legacy", breed)

    override fun spawnOffspringProfile(
        species: NamespacedId,
        location: Location,
        offspring: Offspring,
        profile: String,
        breed: String?,
    ): Individual? = spawnOffspringIf(species, location, offspring, profile, breed) { true }

    override fun spawnOffspringIf(
        species: NamespacedId,
        location: Location,
        offspring: Offspring,
        profile: String,
        breed: String?,
        valid: () -> Boolean,
    ): Individual? =
        attempt(species, location, profile, breed, SpawnCause.OFFSPRING, valid) { spec, id ->
            if (offspring.genes.any { (name, value) -> !validGene(spec.genes[name], value) } ||
                offspring.personality.values.any { it !in 0.0..1.0 } || !spec.traits.keys.containsAll(offspring.traits)
            ) {
                return@attempt refuse("invalid inherited data for $species")
            }
            val wild = roll(id, spec, breed)
            wild.copy(
                stage =
                    spec.stages.firstOrNull { it.name == "baby" }?.name
                        ?: spec.stages.firstOrNull { it.name != "egg" && it.name != "fetus" }?.name,
                genes = wild.genes + offspring.genes,
                personality = wild.personality + offspring.personality,
                traits = offspring.traits.toSet(),
            )
        }?.animal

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
        profile: String = "legacy",
        cause: SpawnCause = SpawnCause.API,
    ): SpawnedAnimal? = attempt(species, location, profile, breed, cause) { spec, id -> roll(id, spec, breed, genes) }

    internal fun matches(placed: SpawnedAnimal): Boolean {
        val saved = codec.read(placed.body.persistentDataContainer) ?: return false
        val data = placed.animal
        return saved.id == data.id && saved.species == data.species && saved.profile.id == data.profile.id
    }

    internal fun populate(
        species: NamespacedId,
        location: Location,
        profile: String,
        breed: String?,
        native: Mob?,
        confirmed: (SpawnedAnimal) -> Boolean,
        valid: () -> Boolean,
    ): SpawnedAnimal? {
        val cause = if (native == null) SpawnCause.POPULATION else SpawnCause.CONVERSION
        return attempt(species, location, profile, breed, cause, valid, native, confirmed) { spec, id ->
            roll(id, spec, breed)
        }
    }

    private fun bodyClass(body: BodySpec): Class<out Entity> =
        when (body) {
            is BodySpec.Vanilla -> checkNotNull(body.type.entityClass)
            is BodySpec.Carrier -> CARRIER_TYPE
        }

    internal fun prepare(
        spec: CompiledSpecies,
        at: Location,
        bodies: CompanionBodies,
        id: UUID,
        assign: (Individual, Mob) -> Individual?,
    ): Pair<Individual, Mob>? {
        val body = emptyBody(spec, at, bodies)
        val data = assign(roll(id, spec, null).coloured(spec), body) ?: return null
        codec.write(body.persistentDataContainer, data)
        return data to body
    }

    internal fun emptyBody(
        spec: CompiledSpecies,
        at: Location,
        bodies: CompanionBodies,
    ): Mob =
        bodies.create(at, bodyClass(spec.body)).apply {
            removeWhenFarAway = false
            (spec.body as? BodySpec.Carrier)?.let { dressCarrier(this, it) }
        }

    /** A new grant has no checkpoint yet. Dismissed and recovering animals are restores. */
    @Suppress("ReturnCount", "TooGenericExceptionCaught")
    internal fun activate(
        data: Individual,
        body: Mob,
        at: Location,
        bodies: CompanionBodies,
        valid: () -> Boolean,
        drawn: () -> Boolean,
    ): Boolean {
        val request =
            AnimalSpawn(
                data.id,
                data.species,
                data.profile.id,
                data.breed,
                SpawnCause.API,
                at.world.uid,
                at.x,
                at.y,
                at.z,
            ).takeIf { data.seenAt == null }

        fun denied(reason: SpawnFailure): Boolean {
            request?.failed(reason)
            return false
        }
        try {
            if (request != null && !AnimalSpawnRequest(request).callEvent()) return denied(SpawnFailure.VETO)
            val spec = species.get(data.species) ?: return denied(SpawnFailure.INVALID)
            if (!matches(body, spec.body) || !current(spec, data, at) || !valid()) {
                return denied(SpawnFailure.STALE)
            }
            if (!restore(body, at, bodies, drawn)) return denied(SpawnFailure.CANCELLED)
        } catch (failure: RuntimeException) {
            request?.failed(SpawnFailure.ERROR)
            throw failure
        }
        if (request != null) AnimalSpawned(request, body.uniqueId).callEvent()
        return true
    }

    private fun matches(
        body: Mob,
        spec: BodySpec,
    ) = body.isCarrier == (spec is BodySpec.Carrier) && bodyClass(spec).isInstance(body)

    private fun restore(
        body: Mob,
        at: Location,
        bodies: CompanionBodies,
        drawn: () -> Boolean,
    ): Boolean {
        val carrier = body.isCarrier
        if (carrier) body.isVisibleByDefault = false
        if (!bodies.place(body, at)) return false
        if (body.isValid) onSpawned(body)
        val admitted = drawn()
        if (!admitted) {
            // A missing body may have unloaded or died. Keep the reservation until it can be reconciled.
            check(body.isValid) { "Companion ${body.uniqueId} disappeared during placement" }
            body.remove()
            check(!body.isValid) { "Companion ${body.uniqueId} survived removal" }
        }
        return admitted
    }

    @Suppress("ReturnCount", "LongParameterList", "TooGenericExceptionCaught")
    private fun attempt(
        species: NamespacedId,
        destination: Location,
        profile: String,
        breed: String?,
        cause: SpawnCause,
        valid: () -> Boolean = { true },
        native: Mob? = null,
        confirmed: (SpawnedAnimal) -> Boolean = { true },
        create: (CompiledSpecies, UUID) -> Individual?,
    ): SpawnedAnimal? {
        val location = destination.clone()
        if (regionized && !Bukkit.isOwnedByCurrentRegion(location)) return refuse("spawn outside the owning region")
        val spawn =
            AnimalSpawn(
                UUID.randomUUID(),
                species,
                profile,
                breed,
                cause,
                location.world.uid,
                location.x,
                location.y,
                location.z,
            )
        val result =
            try {
                if (!AnimalSpawnRequest(spawn).callEvent()) return spawn.failed(SpawnFailure.VETO)
                val placed = admit(spawn, location, valid, native, create)
                if (placed != null && !confirmed(placed)) return spawn.failed(SpawnFailure.STALE)
                placed
            } catch (failure: RuntimeException) {
                spawn.failed(SpawnFailure.ERROR)
                throw failure
            }
        if (result != null) AnimalSpawned(spawn, result.body.uniqueId).callEvent()
        return result
    }

    @Suppress("ReturnCount")
    private fun admit(
        spawn: AnimalSpawn,
        location: Location,
        valid: () -> Boolean,
        native: Mob?,
        create: (CompiledSpecies, UUID) -> Individual?,
    ): SpawnedAnimal? {
        val spec =
            species.get(spawn.species)
                ?: return spawn.failed(SpawnFailure.INVALID, "there is no species ${spawn.species}")
        if (spawn.breed != null && spawn.breed !in spec.breeds) {
            return spawn.failed(SpawnFailure.INVALID, "the species ${spawn.species} has no breed ${spawn.breed}")
        }
        val policy =
            resolve(spawn)
                ?: return spawn.failed(SpawnFailure.INVALID, "unavailable profile ${spawn.profile} for ${spec.id}")
        if (spawn.cause == SpawnCause.OFFSPRING && !policy.allows("reproduction")) {
            return spawn.failed(SpawnFailure.DENIED, "reproduction disabled")
        }
        if (!permitted(policy, location)) {
            return spawn.failed(SpawnFailure.DENIED, "spawn denied at destination")
        }
        val individual = create(spec, spawn.id) ?: return spawn.failed(SpawnFailure.INVALID)
        val data = individual.coloured(spec).copy(profile = policy)
        if (!current(spec, data, location)) {
            return spawn.failed(SpawnFailure.DENIED, "model unavailable for ${spec.id}")
        }
        if (!ready(spawn.cause, spec, data, location) || !valid()) {
            return spawn.failed(SpawnFailure.STALE)
        }
        val result =
            if (native == null) {
                place(data, spec.body, bodyClass(spec.body), location, spawn.cause == SpawnCause.POPULATION)
            } else {
                SpawnedAnimal(data, native, native.removeWhenFarAway)
            }
        return result ?: spawn.failed(SpawnFailure.CANCELLED)
    }

    private fun ready(
        cause: SpawnCause,
        spec: CompiledSpecies,
        data: Individual,
        at: Location,
    ): Boolean {
        // Ambient admission never requests a chunk, even if a listener unloaded it.
        if (cause == SpawnCause.POPULATION || cause == SpawnCause.CONVERSION) return at.isChunkLoaded
        at.chunk.load()
        return current(spec, data, at)
    }

    // The director must have the body and its original despawn policy before binding can call listeners.
    internal fun bindPopulation(placed: SpawnedAnimal) {
        val body = placed.body
        if (placed.nativeDespawn != null) {
            codec.write(body.persistentDataContainer, placed.animal)
            (body as Mob).removeWhenFarAway = false
        }
        if (body.isValid) onSpawned(body)
    }

    private fun permitted(
        policy: AnimalProfile,
        at: Location,
    ) = profiles?.permits(policy, ProfileAction.SPAWN, at) != false &&
        profiles?.permits(policy, ProfileAction.ENTER, at) != false

    private fun current(
        spec: CompiledSpecies,
        data: Individual,
        location: Location,
    ): Boolean {
        if (spec.body is BodySpec.Carrier && (!admitCarrier(data, location, null) || species.get(spec.id) !== spec)) {
            return false
        }
        return profiles == null || profiles.resolve(data.profile.id, spec.id) === data.profile
    }

    private fun resolve(spawn: AnimalSpawn): AnimalProfile? =
        profiles?.resolve(spawn.profile, spawn.species)
            ?: AnimalProfile.LEGACY.takeIf { profiles == null && spawn.profile == "legacy" }

    private fun <T : Entity> place(
        data: Individual,
        body: BodySpec,
        type: Class<T>,
        location: Location,
        population: Boolean,
    ): SpawnedAnimal? {
        val entity =
            location.world.spawn(location, type, CreatureSpawnEvent.SpawnReason.CUSTOM) { spawned ->
                // The data must be there before other CreatureSpawnEvent listeners look at the body.
                if (spawned is LivingEntity) spawned.removeWhenFarAway = false
                if (body is BodySpec.Carrier && spawned is Mob) {
                    dressCarrier(spawned, body)
                    spawned.isVisibleByDefault = false
                }
                codec.write(spawned.persistentDataContainer, data)
            }
        // The director accounts for even an ambiguous disappearance before reporting its result.
        if (population) return SpawnedAnimal(data, entity)
        if (entity.isValid) onSpawned(entity)
        // Binding can itself fire listeners. A carrier needs a live tracker before we publish success.
        val accepted = body !is BodySpec.Carrier || admitCarrier(data, entity.location, entity)
        if (!accepted && !entity.isDead && codec.read(entity.persistentDataContainer)?.id == data.id) entity.remove()
        return if (accepted && !entity.isDead) SpawnedAnimal(data.activeData(data.profile::allows), entity) else null
    }

    private fun AnimalSpawn.failed(
        reason: SpawnFailure,
        detail: String? = null,
    ): Nothing? {
        AnimalSpawnFailed(this, reason).callEvent()
        return detail?.let(::refuse)
    }

    private fun refuse(reason: String): Nothing? {
        log("MAnimals: cannot spawn: $reason")
        return null
    }

    private fun roll(
        id: UUID,
        spec: CompiledSpecies,
        breed: String?,
        genes: Map<String, Double> = emptyMap(),
    ): Individual {
        val seed = random.nextInt(Int.MAX_VALUE).toLong().shl(Int.SIZE_BITS) or random.nextInt(Int.MAX_VALUE).toLong()
        val stream = SeededRandom(seed).stream(GENE_STREAM)
        // R-GEN-06: a breed mean turns the wild roll into a normal one; without one the roll is uniform.
        val means = breed?.let(spec.breeds::get)?.geneMeans.orEmpty()
        return Individual(
            id = id,
            species = spec.id,
            breed = breed,
            seed = seed,
            genes =
                spec.genes.mapValues { (name, gene) ->
                    val fixed = genes[name]
                    if (fixed != null && gene is GeneSpec.Range && fixed in gene.min..gene.max) {
                        Gene.Number(fixed)
                    } else {
                        roll(gene, means[name], stream)
                    }
                },
        ).withPersonality(spec, settings().personalitySpread, axes())
    }
}

private const val COLOUR_STREAM = 3L

private fun Individual.coloured(spec: CompiledSpecies): Individual =
    copy(variant = spec.variantFor(breed, genes, SeededRandom(seed).stream(COLOUR_STREAM).nextDouble()))

private fun validGene(
    spec: GeneSpec?,
    gene: Gene,
): Boolean =
    when (spec) {
        is GeneSpec.Range -> gene is Gene.Number && gene.value in spec.min..spec.max
        is GeneSpec.Alleles -> gene is Gene.Alleles && gene.first in spec.alleles && gene.second in spec.alleles
        null -> false
    }

private fun roll(
    spec: GeneSpec,
    mean: Double?,
    random: RandomSource,
): Gene =
    when (spec) {
        is GeneSpec.Range -> {
            val kept = wildRoll(spec.min, spec.max, mean, spec.sd, random)
            Gene.Number(if (spec.isDuration) kept.roundToLong().toDouble() else kept)
        }

        is GeneSpec.Alleles -> {
            Gene.Alleles(
                spec.alleles[random.nextInt(spec.alleles.size)],
                spec.alleles[random.nextInt(spec.alleles.size)],
            )
        }
    }
