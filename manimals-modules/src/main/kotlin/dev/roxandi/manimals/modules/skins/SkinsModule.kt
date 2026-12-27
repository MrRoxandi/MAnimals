package dev.roxandi.manimals.modules.skins

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.SkinProvider
import dev.roxandi.manimals.api.SkinReasons
import dev.roxandi.manimals.api.Skins
import dev.roxandi.manimals.engine.model.missingTags
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.skins.domain.chances
import dev.roxandi.manimals.modules.skins.domain.refusal
import dev.roxandi.manimals.modules.skins.domain.rolled
import dev.roxandi.manimals.modules.skins.domain.usable
import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.entity.Cat
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import java.util.concurrent.CopyOnWriteArrayList

/** Skins of animals: who owns them, putting them on and the rare colour of a newborn (R-SKIN-01 … R-SKIN-03). */
@Suppress("TooManyFunctions", "ReturnCount")
public class SkinsModule(
    private val services: MAnimals,
) : AnimalModule,
    Skins {
    override val id: NamespacedId = NamespacedId.of("skins")
    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("cosmetics"))

    private val providers = CopyOnWriteArrayList<SkinProvider>()
    private val control get() = services.control()

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(SkinsData)
    }

    override fun addProvider(provider: SkinProvider) {
        providers += provider
    }

    override fun available(
        animal: Animal,
        player: Player,
    ): Set<String> =
        if (!control.allows(
                animal,
                "skins",
            )
        ) {
            emptySet()
        } else {
            usable(
                known(animal),
                state(animal).let { it.owned + it.temporary.filterValues { end -> end > services.gameTick() }.keys },
                ofPlayer(player, animal.species),
                provided(player, animal),
            )
        }

    override fun set(
        animal: Animal,
        player: Player,
        skin: String?,
    ): String? {
        // TODO(Q-266): only the actual owner may change a bound skin.
        val bound = services.species().get(animal.species)?.ownerBound == true
        val wrongOwner = bound && services.taming()?.owner(animal) != player.uniqueId
        if (!control.allows(animal, "skins") || wrongOwner ||
            services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) != true
        ) {
            return SkinReasons.NOT_ALLOWED
        }
        val reason = refusal(skin, known(animal), available(animal, player), skin != null && tagsMissing(animal, skin))
        if (reason != null) return reason
        return if (applySkin(animal, skin)) null else SkinReasons.NOT_ALLOWED
    }

    override fun grant(
        player: Player,
        species: NamespacedId,
        skin: String,
    ): Boolean {
        val spec = services.species().get(species) ?: return false
        if (skin !in spec.skins) return false
        val all = collection(player)
        player.persistentDataContainer.set(KEY, PersistentDataType.LIST.strings(), (all + "$species|$skin").toList())
        return true
    }

    override fun grant(
        animal: Animal,
        skin: String,
    ): Boolean {
        if (!control.allows(animal, "skins") || skin !in known(animal)) return false
        val current = state(animal)
        val permanent = current.copy(owned = current.owned + skin, temporary = current.temporary - skin)
        return control.writeData(animal, SkinsData, permanent)
    }

    override fun grantUntil(
        animal: Animal,
        skin: String,
        expiresAtTick: Long,
    ): Boolean {
        if (expiresAtTick <= services.gameTick() || !control.allows(animal, "skins") || skin !in known(animal)) {
            return false
        }
        val current = state(animal)
        if (skin in current.owned || (current.temporary[skin] ?: 0) >= expiresAtTick) return true
        val extended = current.copy(temporary = current.temporary + (skin to expiresAtTick))
        return control.writeData(animal, SkinsData, extended)
    }

    override fun expireTrials(animal: Animal) {
        if (control.allows(animal, "skins")) expire(animal)
    }

    private fun expire(animal: Animal): SkinState {
        val current = state(animal)
        if (current.temporary.isEmpty()) return current
        val now = services.gameTick()
        val expired = current.temporary.filterValues { it <= now }.keys
        if (expired.isEmpty()) return current
        val live = services.animals().loaded(animal.id) ?: animal
        val skin = live.skin
        if (skin != null && skin in expired && skin !in current.owned) {
            if (!retained(live, skin) && !applySkin(live, null)) return current
        }
        val latest = state(live)
        val remaining = latest.copy(temporary = latest.temporary.filterValues { it > now })
        control.writeData(live, SkinsData, remaining)
        return remaining
    }

    private fun retained(
        animal: Animal,
        skin: String,
    ): Boolean {
        val owner = services.taming()?.owner(animal)?.let(Bukkit::getPlayer) ?: return false
        return owner.server.isOwnedByCurrentRegion(owner) && skin in available(animal, owner)
    }

    override fun onMaterialize(animal: Animal) {
        if (!control.allows(animal, "skins")) {
            nativeCoat(animal, null)
            return
        }
        val live = services.animals().loaded(animal.id) ?: animal
        nativeCoat(live, live.skin)
        expire(live)
    }

    private fun applySkin(
        animal: Animal,
        skin: String?,
    ): Boolean {
        if (!control.setSkin(animal, skin)) return false
        nativeCoat(animal, skin)
        return true
    }

    private fun nativeCoat(
        animal: Animal,
        skin: String?,
    ) {
        if (animal.species != NamespacedId.of("cat")) return
        val profile = control.profile(animal) ?: return
        if (profile.id != "companion" && !profile.allowAdoption) return
        val cat = control.body(animal) as? Cat ?: return
        val base =
            when (animal.variant) {
                "vanilla_tabby" -> Cat.Type.TABBY
                "vanilla_red" -> Cat.Type.RED
                else -> return
            }
        cat.catType =
            when (skin) {
                "black" -> Cat.Type.BLACK
                "calico" -> Cat.Type.CALICO
                else -> base
            }
    }

    // R-SKIN-01: the rare colour is rolled once, from the animal itself, so a reload does not change it.
    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val current = expire(animal)
        if (current.rolled) return
        val spec = services.species().get(animal.species) ?: return
        val skins = spec.skins.filterValues { it.allows(animal.breed) }
        val default = if (spec.defaultSkin == "by_breed") animal.breed else spec.defaultSkin
        val skin =
            rolled(
                chances(skins, animal.genes),
                SeededRandom(animal.id.leastSignificantBits).stream(STREAM).nextDouble(),
            ) ?: default?.takeIf { it in skins }
        if (!control.writeData(
                animal,
                SkinsData,
                current.copy(owned = current.owned + listOfNotNull(skin), rolled = true),
            )
        ) {
            return
        }
        if (skin != null && animal.skin == null && !tagsMissing(animal, skin)) applySkin(animal, skin)
    }

    private fun known(animal: Animal): Set<String> =
        services
            .species()
            .get(animal.species)
            ?.skins
            ?.filterValues { it.allows(animal.breed) }
            ?.keys
            .orEmpty()

    private fun state(animal: Animal): SkinState =
        try {
            control.readData(animal, SkinsData) ?: SkinState()
        } catch (_: IllegalArgumentException) {
            SkinState()
        }

    private fun ofPlayer(
        player: Player,
        species: NamespacedId,
    ): Set<String> =
        collection(player)
            .filter { it.substringBefore('|') == species.toString() }
            .mapTo(linkedSetOf()) { it.substringAfter('|') }

    private fun collection(player: Player): Set<String> =
        player.persistentDataContainer
            .get(KEY, PersistentDataType.LIST.strings())
            .orEmpty()
            .toSet()

    private fun provided(
        player: Player,
        animal: Animal,
    ): Set<String> = providers.flatMapTo(linkedSetOf()) { it.skins(player, animal.species) }

    // R-SKIN-03: a skin whose model lacks a tag bone of the model of the animal would lose a cosmetic or a seat.
    private fun tagsMissing(
        animal: Animal,
        skin: String,
    ): Boolean {
        val backend = services.models() ?: return false
        val stage = animal.stage ?: return false
        val spec = services.species().get(animal.species) ?: return false
        val stages = spec.skins[skin]?.stages ?: return false
        val model = stages[stage]?.model ?: stages["*"]?.model ?: return false
        val breed = spec.breeds[animal.breed]
        val natural = breed?.variants?.get(animal.variant) ?: spec.variants[animal.variant]
        val base =
            natural?.stages?.get(stage)?.model ?: natural?.stages?.get("*")?.model
                ?: breed?.stages?.get(stage)?.model ?: spec.stages.firstOrNull { it.name == stage }?.model
        val original = base?.let(::modelId) ?: control.modelOf(animal) ?: return false
        val id = modelId(model) ?: return true
        return missingTags(backend.listBones(original), backend.listBones(id)).isNotEmpty()
    }

    private fun modelId(name: String): NamespacedId? = NamespacedId.parse(if (':' in name) name else "manimals:$name")

    private companion object {
        val KEY = NamespacedKey("manimals", "skins")
        const val STREAM = 0x5C14L
    }
}
