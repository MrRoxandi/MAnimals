package dev.roxandi.manimals.modules.shared

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalProfiles
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticReasons
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RegionRestriction
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.core.registry.CoreRegistries
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.LeatherArmorMeta
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

internal val HORSE = NamespacedId.of("horse")
internal val MODEL = NamespacedId.of("horse_model")

internal class RegionPolicy(
    val rule: RegionRestriction,
) : AnimalProfiles {
    override fun permits(
        profile: AnimalProfile,
        action: ProfileAction,
        at: Location,
    ) = rule.allows(profile, action, at)

    override fun change(
        animal: Animal,
        id: String,
    ) = error("not used")

    override fun resolve(
        id: String,
        species: NamespacedId,
    ) = error("not used")

    override fun restrict(restriction: RegionRestriction) = error("not used")
}

internal class Pony(
    override val id: UUID,
    override val stage: String? = "adult",
    override var breed: String? = null,
) : Animal {
    override var profile = AnimalProfile.LEGACY
    override var livedTicks = 0L
    override var skin: String? = null
    override var traits: Set<String> = emptySet()
    override val species = HORSE
}

internal class Tracker : ModelTracker

internal class FakeBackend(
    val bones: MutableMap<NamespacedId, Set<String>>,
) : ModelBackend {
    val journal = mutableListOf<String>()
    val transforms = mutableMapOf<String, ModelTransform>()

    override fun spawnTracker(
        entity: Entity,
        model: NamespacedId,
    ): ModelTracker? = null

    override fun removeTracker(entity: Entity) = Unit

    override fun playAnimation(
        tracker: ModelTracker,
        name: String,
        mode: AnimationMode,
    ) = Unit

    override fun stopAnimation(tracker: ModelTracker) = Unit

    override fun setTint(
        tracker: ModelTracker,
        bone: String,
        color: Color?,
    ) {
        journal += "tint $bone ${color?.asRGB()}"
    }

    override fun setPartVisible(
        tracker: ModelTracker,
        bone: String,
        visible: Boolean,
    ) {
        journal += "visible $bone $visible"
    }

    override fun boneWorldTransform(
        tracker: ModelTracker,
        bone: String,
    ): ModelTransform? = transforms[bone]

    override fun attach(
        tracker: ModelTracker,
        boneTag: String,
        model: NamespacedId,
        fit: ModelTransform,
    ) {
        journal += "attach $boneTag ${model.path}"
    }

    override fun detach(
        tracker: ModelTracker,
        boneTag: String,
    ) {
        journal += "detach $boneTag"
    }

    override fun listBones(model: NamespacedId): Set<String> = bones[model].orEmpty()

    override fun listAnimations(model: NamespacedId): Map<String, Long> = emptyMap()
}

internal open class ModuleRig :
    MAnimals,
    AnimalControl,
    Animals,
    Species,
    Ownership {
    var local = true
    val server =
        MockBukkit.mock(
            object : org.mockbukkit.mockbukkit.ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = local
            },
        )
    val world = server.addSimpleWorld("farm")
    val backend = FakeBackend(mutableMapOf(MODEL to emptySet()))
    val data = mutableMapOf<UUID, Any>()
    val pony = Pony(UUID(1, 1))
    var tracker: ModelTracker? = Tracker()
    var mayManage = true
    var speciesTags: Set<String> = emptySet()
    var catalog: Map<String, Cosmetic> = emptyMap()
    var slots: Map<String, CosmeticSlotSpec> = emptyMap()
    var maxAttached: Int? = null
    var skins: Map<String, dev.roxandi.manimals.api.CompiledSkin> = emptyMap()
    var defaultSkin: String? = null
    var ownerBound = false
    var skinOwner: UUID? = null
    val skinned = mutableListOf<String?>()
    var now = 0L

    override fun gameTick(): Long = now

    var bodyOf: Mob? = null
    var enabledIds: Set<String> = emptySet()
    var stages: List<dev.roxandi.manimals.api.StageSpec> = emptyList()
    val emitted = mutableListOf<String>()
    var riding: dev.roxandi.manimals.api.RidingSpec? = null
    var breeds = emptyMap<String, dev.roxandi.manimals.api.CompiledBreed>()
    var movement = MovementClass.GROUND
    var traits = emptyMap<String, dev.roxandi.manimals.api.TraitSpec>()
    var trust = 0.0
    var guard: dev.roxandi.manimals.api.providers.ProtectionProvider? = null
    var wornIds: List<String> = emptyList()

    init {
        server.registerEntity(HorseMock(server, pony.id))
    }

    override fun animals(): Animals = this

    override fun protection() = guard

    var policy: RegionPolicy? = null

    override fun profiles() = policy

    override fun control(): AnimalControl = this

    override fun species(): Species = this

    var ownershipEnabled = true

    override fun ownership(): Ownership? = if (ownershipEnabled) this else null

    override fun models(): ModelBackend = backend

    override fun cosmeticCatalog() = catalog

    override fun spawner() = error("not used")

    override fun modules(): Modules =
        object : Modules {
            override fun all() = emptyList<AnimalModule>()

            override fun get(id: NamespacedId): AnimalModule? = null
        }

    override fun texts() =
        object : dev.roxandi.manimals.api.Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ) = key
        }

    override fun taming() =
        object : dev.roxandi.manimals.api.Taming {
            override fun owner(animal: Animal): UUID? = skinOwner

            override fun trust(animal: Animal) = trust

            override fun tame(
                animal: Animal,
                player: UUID,
                method: String,
                trust: Double,
            ) = false

            override fun capture(
                animal: Animal,
                player: Player,
                base: Double,
                healthShare: Double,
            ) = false

            override fun addTrust(
                animal: Animal,
                delta: Double,
                reason: String,
            ): Double {
                trust += delta
                return trust
            }

            override fun abandon(
                animal: Animal,
                reason: String,
            ) = false
        }

    override fun cosmetics() =
        object : dev.roxandi.manimals.api.Cosmetics {
            override fun catalog() = emptyMap<String, Cosmetic>()

            override fun worn(animal: Animal) = mapOf("saddle" to wornIds)

            override fun enabled(animal: Animal) = enabledIds

            override fun of(item: ItemStack): Cosmetic? = null

            override fun check(
                animal: Animal,
                item: ItemStack,
            ): String? = null

            override fun equip(
                animal: Animal,
                player: Player,
                item: ItemStack,
            ): String? = null

            override fun unequip(
                animal: Animal,
                player: Player,
                slot: String,
            ) = false
        }

    override fun card() = CardSettings()

    override fun get(entity: Entity): Animal? = pony

    override fun get(id: NamespacedId): CompiledSpecies? =
        CompiledSpecies(
            id = HORSE,
            name = "Horse",
            body = BodySpec.Vanilla(EntityType.HORSE),
            movement = movement,
            stages = stages,
            modules = emptyList(),
            animations = emptyMap(),
            animationFallback = emptyMap(),
            tags = speciesTags,
            genes = emptyMap(),
            personality = emptyMap(),
            breeds = breeds,
            cosmeticSlots = slots,
            maxAttached = maxAttached,
            removedGoals = emptySet(),
            templates = listOf("ungulate"),
            skins = skins,
            defaultSkin = defaultSkin,
            ownerBound = ownerBound,
            riding = riding,
            traits = traits,
        )

    override fun all(): Collection<CompiledSpecies> = listOfNotNull(get(HORSE))

    override fun tracker(animal: Animal) = tracker

    override fun setSkin(
        animal: Animal,
        skin: String?,
    ): Boolean {
        skinned += skin
        (animal as? Pony)?.skin = skin
        return true
    }

    override fun modelOf(animal: Animal) = MODEL

    override fun body(animal: Animal): Mob? = bodyOf

    override fun needs(animal: Animal) = emptyMap<NamespacedId, Double>()

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) = Unit

    override fun weight(animal: Animal) = 1.0

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) = Unit

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) {
        emitted += event
    }

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) = Unit

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = data[animal.id] as T?

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        data[animal.id] = value
        return true
    }

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = mayManage

    override fun access(animal: Animal) = emptyMap<UUID, Set<String>>()

    override fun grant(
        animal: Animal,
        player: UUID,
        rights: Set<String>,
    ) = false

    override fun revoke(
        animal: Animal,
        player: UUID,
    ) = false

    override fun release(animal: Animal) = false

    override fun rename(
        animal: Animal,
        name: String?,
    ) = false

    override fun owned(player: UUID) = emptyList<OwnedAnimal>()

    override fun limit(player: Player) = 1

    override fun addGroups(provider: AccessGroupProvider) = Unit

    override fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit,
    ) = done(false)
}
