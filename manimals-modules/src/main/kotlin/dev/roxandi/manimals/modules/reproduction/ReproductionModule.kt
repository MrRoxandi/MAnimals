package dev.roxandi.manimals.modules.reproduction

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBirthEvent
import dev.roxandi.manimals.api.AnimalBreedEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Imprint
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.Reproduction
import dev.roxandi.manimals.api.ReproductionSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.reproduction.domain.Mate
import dev.roxandi.manimals.modules.reproduction.domain.canConceive
import dev.roxandi.manimals.modules.reproduction.domain.fertility
import dev.roxandi.manimals.modules.shared.female
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ExecutionException

/** Persistent conception, pregnancy and laying. The egg listener runs incubation independently of both parents. */
@Suppress("TooManyFunctions", "ReturnCount")
public class ReproductionModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val async: (() -> Unit) -> Unit,
    private val nextTick: (Entity, Long, () -> Unit) -> Unit,
    private val forEachLoaded: ((Entity) -> Unit) -> Unit,
    private val nearbyEntities: (Location, Double) -> Collection<Entity>,
    private val canImprint: (UUID) -> Boolean,
) : AnimalModule,
    Reproduction {
    override val id: NamespacedId = NamespacedId.of("reproduction")

    private lateinit var registries: Registries
    private val control get() = services.control()
    private var eggs: FertileEggs? = null

    override fun onLoad(registries: Registries) {
        this.registries = registries
        registries.moduleData.register(ReproductionData)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        eggs = FertileEggs(plugin, services, registries.itemProviders, nextTick, nearbyEntities, ::birth)
        eggs?.start(forEachLoaded)
    }

    override fun onDisable() {
        eggs?.stop()
        eggs = null
    }

    override fun imprint(animal: Animal): Imprint? = state(animal)?.imprint

    override fun hungerMultiplier(animal: Animal): Double {
        val reproduction = services.species().get(animal.species)?.reproduction ?: return 1.0
        if (reproduction.hungerMultiplier == 1.0 || reproduction.incubation != null) return 1.0
        return if (state(animal)?.pregnancy != null) reproduction.hungerMultiplier else 1.0
    }

    override fun castrate(animal: Animal): Boolean {
        val current = state(animal) ?: return false
        if (current.castrated || current.pregnancy != null) return false
        return control.writeData(animal, ReproductionData, current.copy(castrated = true))
    }

    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        if (!player.isSneaking || !player.hasPermission("manimals.breed")) return false
        val config = services.species().get(animal.species)?.reproduction ?: return false
        val used = registries.itemProviders.refOf(item) ?: return false
        // TODO(Q-264): leave player interactions opt-in and do not consume the selector.
        return when (used) {
            config.castrationItem -> {
                allowed(animal, player, AccessRights.MANAGE) && castrate(animal)
            }

            config.pairingItem -> {
                allowed(animal, player, AccessRights.BREED) &&
                    selectPartner(animal, config.pairingRadius, player)
            }

            else -> {
                false
            }
        }
    }

    private fun allowed(
        animal: Animal,
        player: Player,
        right: String,
    ): Boolean =
        player.hasPermission("manimals.ownership.bypass") ||
            (services.ownership()?.can(animal, player.uniqueId, right) ?: (right == AccessRights.BREED))

    private fun selectPartner(
        animal: Animal,
        radius: Double,
        player: Player,
    ): Boolean {
        val body = control.body(animal) ?: return false
        if (radius <= 0) return false
        val where = body.location
        val match =
            nearbyEntities(where, radius)
                .filterIsInstance<Mob>()
                .filter { plugin.server.isOwnedByCurrentRegion(it) }
                .filter { it != body && it.location.distanceSquared(where) <= radius * radius }
                .sortedBy { it.location.distanceSquared(where) }
                .asSequence()
                .mapNotNull { services.animals().get(it) }
                .firstOrNull { pairing(animal, it) != null && allowed(it, player, AccessRights.BREED) } ?: return false
        breed(animal, match, player.uniqueId) {}
        return true
    }

    override fun breed(
        first: Animal,
        second: Animal,
        result: (Boolean) -> Unit,
    ): Unit = breed(first, second, null, result)

    private fun permitted(
        pair: Pairing,
        actor: UUID?,
    ): Boolean {
        if (services.protection()?.allowed(ProtectionFlags.BREED, pair.dam.body.location) == false) return false
        if (actor == null) return true
        val player = plugin.server.getPlayer(actor)?.takeIf { plugin.server.isOwnedByCurrentRegion(it) } ?: return false
        return player.hasPermission("manimals.breed") &&
            allowed(pair.dam.animal, player, AccessRights.BREED) &&
            allowed(pair.sire.animal, player, AccessRights.BREED)
    }

    private fun breed(
        first: Animal,
        second: Animal,
        actor: UUID?,
        result: (Boolean) -> Unit,
    ) {
        val pair = pairing(first, second)
        if (pair == null || !permitted(pair, actor)) {
            result(false)
            return
        }
        val pedigree = services.pedigree()
        if (pedigree == null || pair.dam.settings.inbreedingPenalty == 0.0) {
            result(conceive(pair, 0.0))
        } else {
            async {
                val kinship =
                    try {
                        pedigree.inbreeding(pair.sire.animal.id, pair.dam.animal.id)
                    } catch (failure: ExecutionException) {
                        plugin.logger.warning("Cannot check pedigree for breeding: ${failure.cause?.message}")
                        null
                    }
                nextTick(pair.dam.body, 1) {
                    val current = pairing(first, second)
                    result(
                        current != null && kinship != null && permitted(current, actor) && conceive(current, kinship),
                    )
                }
            }
        }
    }

    private fun pairing(
        first: Animal,
        second: Animal,
    ): Pairing? {
        val firstParent = parent(first) ?: return null
        val secondParent = parent(second) ?: return null
        val (dam, sire) = if (firstParent.mate.female) firstParent to secondParent else secondParent to firstParent
        val radius = dam.settings.pairingRadius
        val close =
            dam.body.world == sire.body.world &&
                (radius <= 0 || dam.body.location.distanceSquared(sire.body.location) <= radius * radius)
        if (!canConceive(dam.mate, sire.mate, dam.settings.minHunger, close)) return null
        val species = hybrid(dam.species, sire.species)?.let(services.species()::get)
        return species?.let { Pairing(dam, sire, it.id) }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun parent(animal: Animal): Parent? {
        val body = control.body(animal)?.takeIf { plugin.server.isOwnedByCurrentRegion(it) } ?: return null
        if (!body.isValid || body.isDead) return null
        val current = services.animals().get(body) ?: return null
        val species = services.species().get(current.species) ?: return null
        val settings = species.reproduction ?: return null
        val stored = state(current) ?: return null
        val season =
            registries.seasonProviders
                .all()
                .firstOrNull()
                ?.season(body.world)
                ?.lowercase()
        val mate =
            Mate(
                female = current.female(),
                adult = current.stage == "adult" || (current.stage == null && species.stages.isEmpty()),
                hunger = control.needs(current)[HUNGER] ?: current.needs[HUNGER] ?: 100.0,
                available = stored.pregnancy == null && stored.cooldownUntil <= services.gameTick(),
                sterile = stored.castrated || species.sterile,
                inSeason = season == null || settings.seasons.isEmpty() || season in settings.seasons,
            )
        return Parent(current, species, body, settings, stored, mate)
    }

    private fun conceive(
        pair: Pairing,
        kinship: Double,
    ): Boolean {
        if (services.genetics() == null) return false
        val dam = pair.dam
        val sire = pair.sire
        val now = services.gameTick()
        val seed = dam.animal.id.mostSignificantBits xor sire.animal.id.leastSignificantBits xor now
        if (SeededRandom(seed).nextDouble() >= fertility(1.0, kinship, dam.settings.inbreedingPenalty)) return false
        val event = AnimalBreedEvent(dam.animal, sire.animal, dam.body.location, pair.species)
        if (!event.callEvent()) return false
        if (!control.allows(dam.animal, "reproduction") || !control.allows(sire.animal, "reproduction")) return false
        val sireData = Offspring(sire.animal.genes.toMap(), sire.animal.traits.toSet(), sire.animal.personality.toMap())
        val snapshot = ParentSnapshot(sire.animal.id, sire.species.id, sireData)
        val due = deadline(now, dam.settings.gestation)
        val pregnancy = Pregnancy(snapshot, pair.species, due, seed)
        control.writeData(
            sire.animal,
            ReproductionData,
            sire.state.copy(cooldownUntil = deadline(now, sire.settings.maleCooldown)),
        )
        return control.writeData(
            dam.animal,
            ReproductionData,
            dam.state.copy(
                cooldownUntil = deadline(due, dam.settings.femaleCooldown),
                pregnancy = pregnancy,
            ),
        )
    }

    override fun onSimulate(turn: SimulationTurn) {
        val dam = turn.animal
        val reproduction = services.species().get(dam.species)?.reproduction ?: return
        val stored = state(dam) ?: return
        val pregnancy = stored.pregnancy ?: return
        if (turn.catchUp) {
            pauseUnsimulatedTime(turn, stored, pregnancy)
            return
        }
        if (services.gameTick() < pregnancy.due) return
        val body = control.body(dam) ?: return
        val inherited =
            services.genetics()?.offspring(
                pregnancy.species,
                dam,
                pregnancy.sire,
                pregnancy.seed xor pregnancy.laid.toLong(),
            )
                ?: return
        val incubation = reproduction.incubation
        if (incubation == null) {
            val parents = Parents(pregnancy.sire.id, dam.id)
            val where = body.location
            val pre = AnimalBirthEvent.Pre(pregnancy.species, parents, where.clone(), inherited)
            if (!pre.callEvent() || control.body(dam) !== body) return
            deliver(dam, stored, null) {
                spawn(pre, where, null, dam.profile.id) {
                    control.body(dam) === body && control.profile(dam) === dam.profile &&
                        state(dam) == stored.copy(pregnancy = null)
                }
            }
        } else {
            val egg =
                FertileEgg(
                    UUID.nameUUIDFromBytes("${dam.id}/${pregnancy.seed}/${pregnancy.laid}".toByteArray()),
                    pregnancy.species,
                    dam.species,
                    pregnancy.sire.id,
                    dam.id,
                    inherited,
                    profile = dam.profile.id,
                )
            val next = pregnancy.copy(laid = pregnancy.laid + 1).takeIf { it.laid < incubation.clutch }
            deliver(dam, stored, next) { eggs?.lay(body.location, incubation, egg) == true }
        }
    }

    private fun deliver(
        dam: Animal,
        stored: BreedingState,
        next: Pregnancy?,
        spawn: () -> Boolean,
    ) {
        if (state(dam) != stored) return
        // Spawn and birth listeners can re-enter simulation or revoke reproduction.
        control.reserveData(dam, ReproductionData, stored.copy(pregnancy = next), spawn)
    }

    private fun pauseUnsimulatedTime(
        turn: SimulationTurn,
        stored: BreedingState,
        pregnancy: Pregnancy,
    ) {
        val body = control.body(turn.animal) ?: return
        val seen = lastSavedTick(body.persistentDataContainer) ?: return
        val skipped = services.gameTick() - seen - turn.elapsed
        if (skipped <= 0) return
        val shifted =
            stored.copy(
                pregnancy = pregnancy.copy(due = deadline(pregnancy.due, skipped)),
                cooldownUntil = deadline(stored.cooldownUntil, skipped),
            )
        control.writeData(turn.animal, ReproductionData, shifted)
    }

    private fun birth(
        species: NamespacedId,
        parents: Parents,
        where: Location,
        inherited: Offspring,
        imprint: Imprint?,
        profile: String,
    ): Boolean {
        val pre = AnimalBirthEvent.Pre(species, parents, where.clone(), inherited)
        if (!pre.callEvent()) return false
        if (imprint?.owner == true && !canImprint(imprint.player)) return false
        return spawn(pre, where, imprint, profile)
    }

    private fun spawn(
        pre: AnimalBirthEvent.Pre,
        where: Location,
        imprint: Imprint?,
        profile: String,
        valid: () -> Boolean = { true },
    ): Boolean {
        val species = pre.species
        val parents = pre.parents
        val child =
            services.spawner().spawnOffspringIf(species, where, pre.offspring, profile, valid = valid) ?: return false
        if (imprint != null) control.writeData(child, ReproductionData, BreedingState(imprint = imprint))
        services.pedigree()?.birth(child.id, parents.sire, parents.dam, species, child.breed, services.gameTick())
        AnimalBirthEvent(child, parents).callEvent()
        return true
    }

    private fun state(animal: Animal): BreedingState? =
        try {
            if (control.allows(
                    animal,
                    "reproduction",
                )
            ) {
                control.readData(animal, ReproductionData) ?: BreedingState()
            } else {
                null
            }
        } catch (_: IllegalArgumentException) {
            null
        }
}

private val HUNGER = NamespacedId.of("hunger")

private fun hybrid(
    dam: CompiledSpecies,
    sire: CompiledSpecies,
): NamespacedId? = if (dam.id == sire.id) dam.id else dam.hybrids[sire.id] ?: sire.hybrids[dam.id]

private fun deadline(
    now: Long,
    elapsed: Long,
): Long = now + elapsed.coerceIn(0, Long.MAX_VALUE - now)

private data class Parent(
    val animal: Animal,
    val species: CompiledSpecies,
    val body: Mob,
    val settings: ReproductionSpec,
    val state: BreedingState,
    val mate: Mate,
)

private data class Pairing(
    val dam: Parent,
    val sire: Parent,
    val species: NamespacedId,
)
