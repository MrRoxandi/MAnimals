package dev.roxandi.manimals.modules.cosmetics

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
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
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.core.registry.CoreRegistries
import org.bukkit.Color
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

private val HORSE = NamespacedId.of("horse")
private val MODEL = NamespacedId.of("horse_model")

private class Pony(
    override val id: UUID,
    override val stage: String? = "adult",
) : Animal {
    override val species = HORSE
}

private class Tracker : ModelTracker

private class FakeBackend(
    val bones: Map<NamespacedId, Set<String>>,
) : ModelBackend {
    val journal = mutableListOf<String>()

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
    ): ModelTransform? = null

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

private val SADDLE =
    Cosmetic(
        id = "saddle",
        items = mapOf("minecraft:saddle" to null, "minecraft:leather_horse_armor" to "color"),
        slot = "saddle",
        species = mapOf("horse" to CosmeticRender.Part("saddle/leather")),
        templates = emptyMap(),
        hasDefault = true,
        default = null,
        tint = mapOf("color" to listOf("strap")),
        hides = listOf("mane"),
        enables = listOf("riding"),
        requiresStage = "adult",
    )

private val BOW =
    Cosmetic(
        id = "bow",
        items = mapOf("minecraft:name_tag" to null),
        slot = "bows",
        species = emptyMap(),
        templates = mapOf("ungulate" to CosmeticRender.Attach("cosmetics/bow", "cos#head", sizeFromBone = true)),
        hasDefault = false,
        default = null,
    )

private val ARMOR =
    Cosmetic(
        id = "armor",
        items = mapOf("minecraft:iron_horse_armor" to null),
        slot = "armor",
        species = mapOf("horse" to CosmeticRender.Part("armor/iron")),
        templates = emptyMap(),
        hasDefault = false,
        default = null,
        conflicts = listOf("saddle"),
    )

private val CAP =
    Cosmetic(
        id = "cap",
        items = mapOf("minecraft:leather_helmet" to null),
        slot = "head",
        species = mapOf("horse" to CosmeticRender.Attach("cosmetics/cap", "cos#head")),
        templates = emptyMap(),
        hasDefault = false,
        default = null,
    )

private class Rig :
    MAnimals,
    AnimalControl,
    Animals,
    Species,
    Ownership {
    val server = MockBukkit.mock()
    val world = server.addSimpleWorld("farm")
    val backend =
        FakeBackend(
            mapOf(
                MODEL to
                    setOf("part#saddle/leather", "part#armor/iron", "hide#mane", "strap", "cos#head@large", "cos#ear"),
                NamespacedId.of("cosmetics/bow_small") to setOf("a"),
                NamespacedId.of("cosmetics/bow_medium") to setOf("a"),
                NamespacedId.of("cosmetics/cap") to setOf("a"),
            ),
        )
    val data = mutableMapOf<UUID, Any>()
    val pony = Pony(UUID(1, 1))
    var tracker: ModelTracker? = Tracker()
    var mayManage = true
    var catalog = listOf(SADDLE, BOW, ARMOR, CAP).associateBy { it.id }
    var slots =
        mapOf(
            "saddle" to CosmeticSlotSpec(2, emptyList(), 1),
            "armor" to CosmeticSlotSpec(1, emptyList(), 1),
            "bows" to CosmeticSlotSpec(3, listOf("cos#head"), 2),
            "head" to CosmeticSlotSpec(4, listOf("cos#head"), 1),
        )
    var maxAttached: Int? = null

    init {
        server.registerEntity(HorseMock(server, pony.id))
    }

    override fun animals(): Animals = this

    override fun control(): AnimalControl = this

    override fun species(): Species = this

    override fun ownership(): Ownership = this

    override fun models(): ModelBackend = backend

    override fun cosmeticCatalog() = catalog

    override fun spawner() = error("not used")

    override fun modules() = error("not used")

    override fun texts() = error("not used")

    override fun card() = CardSettings()

    override fun get(entity: Entity): Animal? = pony

    override fun get(id: NamespacedId): CompiledSpecies? =
        CompiledSpecies(
            id = HORSE,
            name = "Horse",
            body = BodySpec.Vanilla(EntityType.HORSE),
            movement = MovementClass.GROUND,
            stages = emptyList(),
            modules = emptyList(),
            animations = emptyMap(),
            animationFallback = emptyMap(),
            tags = emptySet(),
            genes = emptyMap(),
            personality = emptyMap(),
            breeds = emptyMap(),
            cosmeticSlots = slots,
            maxAttached = maxAttached,
            removedGoals = emptySet(),
            templates = listOf("ungulate"),
        )

    override fun all(): Collection<CompiledSpecies> = listOfNotNull(get(HORSE))

    override fun tracker(animal: Animal) = tracker

    override fun modelOf(animal: Animal) = MODEL

    override fun body(animal: Animal): Mob? = null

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
    ) = Unit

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

class CosmeticsModuleTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private fun module(rig: Rig): CosmeticsModule {
        val module = CosmeticsModule(rig)
        module.onLoad(CoreRegistries())
        return module
    }

    private fun saddle() = ItemStack(Material.SADDLE)

    @Test
    @Tag("R-COS-03")
    fun `a saddle shows its part, hides the mane and enables riding`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val item = saddle().apply { amount = 2 }
        assertNull(module.equip(rig.pony, player, item))
        assertEquals(1, item.amount)
        assertEquals(listOf("visible hide#mane false", "visible part#saddle/leather true"), rig.backend.journal)
        assertEquals(mapOf("saddle" to listOf("saddle")), module.worn(rig.pony))
        assertEquals(setOf("riding"), module.enabled(rig.pony))
        assertEquals(CosmeticReasons.SLOT_FULL, module.check(rig.pony, saddle()))
    }

    @Test
    @Tag("R-COS-09")
    fun `taking it off brings back what it hid and returns the item`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.equip(rig.pony, player, saddle())
        rig.backend.journal.clear()
        assertTrue(module.unequip(rig.pony, player, "saddle"))
        assertEquals(
            listOf("visible hide#mane true", "visible part#saddle/leather false", "tint strap null"),
            rig.backend.journal,
        )
        assertTrue(player.inventory.contains(Material.SADDLE))
        assertEquals(emptyMap<String, List<String>>(), module.worn(rig.pony).filterValues { it.isNotEmpty() })
        assertFalse(module.unequip(rig.pony, player, "saddle"))
        assertEquals(emptySet<String>(), module.enabled(rig.pony))
    }

    @Test
    @Tag("R-COS-05")
    fun `an item is refused for each reason`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertEquals(CosmeticReasons.NOT_A_COSMETIC, module.equip(rig.pony, player, ItemStack(Material.STONE)))
        rig.mayManage = false
        assertEquals(CosmeticReasons.NOT_ALLOWED, module.equip(rig.pony, player, saddle()))
        rig.mayManage = true
        rig.catalog = rig.catalog + ("saddle" to SADDLE.copyWith(default = null, species = emptyMap()))
        assertEquals(CosmeticReasons.NO_RENDER, module.check(rig.pony, saddle()))
        rig.catalog = rig.catalog + ("saddle" to SADDLE)
        rig.slots = rig.slots - "saddle"
        assertEquals(CosmeticReasons.NO_SLOT, module.check(rig.pony, saddle()))
        rig.slots = rig.slots + ("saddle" to CosmeticSlotSpec(2, emptyList(), 1))
        assertEquals(CosmeticReasons.NOT_A_COSMETIC, module.check(rig.pony, ItemStack(Material.DIRT)))
    }

    @Test
    @Tag("R-COS-05")
    fun `a young animal, a missing bone and a missing model refuse a saddle`() {
        val rig = Rig()
        val module = module(rig)
        assertNull(module.check(rig.pony, saddle()))
        val young = Pony(UUID(1, 2), stage = "baby")
        assertEquals(CosmeticReasons.STAGE, module.check(young, saddle()))
        val noBone = rig.backend.bones.getValue(MODEL) - "part#saddle/leather"
        val bare = Rig2(rig, noBone)
        assertEquals(
            CosmeticReasons.NO_BONE,
            CosmeticsModule(bare)
                .also {
                    it.onLoad(CoreRegistries())
                }.check(rig.pony, saddle()),
        )
    }

    private class Rig2(
        private val rig: Rig,
        bones: Set<String>,
    ) : MAnimals by rig {
        private val backend = FakeBackend(mapOf(MODEL to bones))

        override fun models(): ModelBackend = backend
    }

    @Test
    @Tag("R-COS-05")
    fun `things that do not go together are refused`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.equip(rig.pony, player, saddle())
        assertEquals(CosmeticReasons.CONFLICT, module.check(rig.pony, ItemStack(Material.IRON_HORSE_ARMOR)))
        module.unequip(rig.pony, player, "saddle")
        assertNull(module.check(rig.pony, ItemStack(Material.IRON_HORSE_ARMOR)))
        module.equip(rig.pony, player, ItemStack(Material.IRON_HORSE_ARMOR))
        assertEquals(CosmeticReasons.CONFLICT, module.check(rig.pony, saddle()))
    }

    @Test
    @Tag("R-COS-05")
    fun `a species allows only so many separate models`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.maxAttached = 1
        assertNull(module.equip(rig.pony, player, ItemStack(Material.NAME_TAG)))
        assertEquals(CosmeticReasons.TOO_MANY, module.check(rig.pony, ItemStack(Material.LEATHER_HELMET)))
        rig.maxAttached = 2
        assertNull(module.check(rig.pony, ItemStack(Material.LEATHER_HELMET)))
    }

    @Test
    @Tag("R-COS-06")
    fun `an attached model takes the size of the bone or the nearest one`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.equip(rig.pony, player, ItemStack(Material.NAME_TAG)))
        // The bone is large; there is no large model, so the nearest smaller one is used.
        assertEquals(listOf("attach cos#head@large cosmetics/bow_medium"), rig.backend.journal)
        rig.backend.journal.clear()
        assertTrue(module.unequip(rig.pony, player, "bows"))
        assertEquals(listOf("detach cos#head@large"), rig.backend.journal)
        rig.backend.journal.clear()
        assertNull(module.equip(rig.pony, player, ItemStack(Material.LEATHER_HELMET)))
        assertEquals(listOf("attach cos#head@large cosmetics/cap"), rig.backend.journal)
    }

    @Test
    @Tag("R-COS-02")
    fun `the colour of a dyed item tints the bones of the variant`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val armor =
            ItemStack(Material.LEATHER_HORSE_ARMOR).apply {
                editMeta(LeatherArmorMeta::class.java) { it.setColor(Color.fromRGB(0x112233)) }
            }
        assertNull(module.equip(rig.pony, player, armor))
        assertTrue("tint strap ${0x112233}" in rig.backend.journal, rig.backend.journal.toString())
        module.unequip(rig.pony, player, "saddle")
        assertTrue("tint strap null" in rig.backend.journal)
    }

    @Test
    fun `a model that was drawn again gets everything worn put on again`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.equip(rig.pony, player, saddle())
        val turn = SimulationTurn(rig.pony, Lod.FULL, 1)
        module.onSimulate(turn)
        rig.backend.journal.clear()
        module.onSimulate(turn)
        assertEquals(emptyList<String>(), rig.backend.journal)
        rig.tracker = Tracker()
        module.onSimulate(turn)
        assertEquals(listOf("visible hide#mane false", "visible part#saddle/leather true"), rig.backend.journal)
        rig.tracker = null
        module.onSimulate(turn)
        module.onForget(rig.pony)
    }
}

private fun Cosmetic.copyWith(
    default: CosmeticRender?,
    species: Map<String, CosmeticRender?>,
) = Cosmetic(id, items, slot, species, templates, false, default, tint, hides, enables, conflicts, requiresStage)
