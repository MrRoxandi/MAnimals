package dev.roxandi.manimals.modules.cosmetics

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticEffects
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
import dev.roxandi.manimals.modules.shared.FakeBackend
import dev.roxandi.manimals.modules.shared.MODEL
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.manimals.modules.shared.Pony
import dev.roxandi.manimals.modules.shared.Tracker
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

internal val SADDLE =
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

internal val BOW =
    Cosmetic(
        id = "bow",
        items = mapOf("minecraft:name_tag" to null),
        slot = "bows",
        species = emptyMap(),
        templates = mapOf("ungulate" to CosmeticRender.Attach("cosmetics/bow", "cos#head", sizeFromBone = true)),
        hasDefault = false,
        default = null,
    )

internal val ARMOR =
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

internal val CAP =
    Cosmetic(
        id = "cap",
        items = mapOf("minecraft:leather_helmet" to null),
        slot = "head",
        species = mapOf("horse" to CosmeticRender.Attach("cosmetics/cap", "cos#head")),
        templates = emptyMap(),
        hasDefault = false,
        default = null,
    )

private class Rig : ModuleRig() {
    init {
        catalog = listOf(SADDLE, BOW, ARMOR, CAP).associateBy { it.id }
        slots =
            mapOf(
                "saddle" to CosmeticSlotSpec(2, emptyList(), 1),
                "armor" to CosmeticSlotSpec(1, emptyList(), 1),
                "bows" to CosmeticSlotSpec(3, listOf("cos#head"), 2),
                "head" to CosmeticSlotSpec(4, listOf("cos#head"), 1),
            )
        backend.bones[MODEL] =
            setOf("part#saddle/leather", "part#armor/iron", "hide#mane", "strap", "cos#head@large", "cos#ear")
        backend.bones[NamespacedId.of("cosmetics/bow_small")] = setOf("a")
        backend.bones[NamespacedId.of("cosmetics/bow_medium")] = setOf("a")
        backend.bones[NamespacedId.of("cosmetics/cap")] = setOf("a")
    }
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
    fun `a disabled saddle stays stored and grants no riding until restored`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.equip(rig.pony, player, saddle()))
        rig.pony.profile = AnimalProfile("quiet")
        assertEquals(CosmeticReasons.NOT_ALLOWED, module.check(rig.pony, saddle()))
        assertEquals(CosmeticReasons.NOT_ALLOWED, module.equip(rig.pony, player, saddle()))
        assertFalse(module.unequip(rig.pony, player, "saddle"))
        assertTrue(module.worn(rig.pony).isEmpty())
        assertTrue(module.enabled(rig.pony).isEmpty())
        rig.pony.profile = AnimalProfile.LEGACY
        assertEquals(setOf("riding"), module.enabled(rig.pony))
        assertTrue(module.unequip(rig.pony, player, "saddle"))
    }

    @Test
    fun `without ownership no one can add or take equipment`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.equip(rig.pony, player, saddle()))
        rig.ownershipEnabled = false
        assertFalse(module.unequip(rig.pony, player, "saddle"))
        assertEquals(CosmeticReasons.NOT_ALLOWED, module.equip(rig.pony, player, saddle()))
    }

    @Test
    @Tag("R-COS-05")
    fun `a sized part uses its full bone name for both visibility changes`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.backend.bones[MODEL] = setOf("part#saddle/leather@large")
        assertNull(module.equip(rig.pony, player, saddle()))
        assertTrue(module.unequip(rig.pony, player, "saddle"))
        assertEquals(
            listOf("visible part#saddle/leather@large true", "visible part#saddle/leather@large false"),
            rig.backend.journal.filter { it.startsWith("visible") },
        )
    }

    @Test
    @Tag("R-COS-02")
    fun `version one equipment returns through the item provider with its dye`() {
        val rig = Rig()
        val player = rig.server.addPlayer()
        val data = player.persistentDataContainer
        val old = Worn(mapOf("saddle" to listOf("minecraft:leather_horse_armor;123456")))
        CosmeticsData.encode(old, data)
        rig.data[rig.pony.id] = CosmeticsData.decode(1, data)
        assertTrue(module(rig).unequip(rig.pony, player, "saddle"))
        assertEquals(0x123456, (player.inventory.getItem(0)!!.itemMeta as LeatherArmorMeta).color.asRGB())
    }

    @Test
    @Tag("R-COS-08")
    fun `composite takes the slot bone and the item model and clears both layers on removal`() {
        val rig = Rig()
        val player = rig.server.addPlayer()
        val render =
            CosmeticRender.Composite(
                listOf(
                    CosmeticRender.Part("armor/iron"),
                    CosmeticRender.Attach("missing", null),
                ),
            )
        val cap =
            Cosmetic(
                "cap",
                CAP.items,
                "head",
                emptyMap(),
                emptyMap(),
                true,
                render,
                effects = CosmeticEffects(models = mapOf("minecraft:prize" to "cosmetics/cap", "42" to "other")),
            )
        rig.catalog = mapOf("cap" to cap)
        val item = ItemStack(Material.LEATHER_HELMET)
        // MockBukkit drops item_model when copying leather meta. Exercise the persisted v2 record directly.
        val bytes = snapshot("minecraft:leather_helmet", item).substringAfterLast(';')
        val entry = "minecraft:leather_helmet;;minecraft:prize;42;$bytes"
        rig.data[rig.pony.id] = Worn(mapOf("head" to listOf(entry)))
        val module = module(rig)
        module.onSimulate(SimulationTurn(rig.pony, Lod.FULL, 1))
        assertTrue(module.unequip(rig.pony, player, "head"))
        assertEquals(
            listOf(
                "visible part#armor/iron true",
                "attach cos#head@large cosmetics/cap",
                "visible part#armor/iron false",
                "detach cos#head@large",
            ),
            rig.backend.journal,
        )
    }

    @Test
    @Tag("R-COS-02")
    fun `removing a named item returns the exact item and needs space`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val item = saddle()
        item.editMeta {
            it.displayName(
                net.kyori.adventure.text.Component
                    .text("Prize"),
            )
        }
        val original = item.clone()
        assertNull(module.equip(rig.pony, player, item))
        player.inventory.storageContents =
            Array(player.inventory.storageContents.size) { ItemStack(Material.STONE, 64) }
        assertFalse(module.unequip(rig.pony, player, "saddle"))
        player.inventory.clear()
        assertTrue(module.unequip(rig.pony, player, "saddle"))
        assertEquals(original, player.inventory.getItem(0))
    }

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
    @Tag("R-SKIN-03")
    fun `a skin draws a saddle its own way or forbids it`() {
        val rig = Rig()
        rig.skins =
            mapOf(
                "black" to
                    dev.roxandi.manimals.api.CompiledSkin(
                        "black",
                        null,
                        cosmetics =
                            mapOf("saddle" to CosmeticRender.Part("saddle/black")),
                    ),
                "bare" to
                    dev.roxandi.manimals.api
                        .CompiledSkin("bare", null, cosmetics = mapOf("saddle" to null)),
            )
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.pony.skin = "bare"
        assertEquals(CosmeticReasons.NO_RENDER, module.check(rig.pony, saddle()))
        rig.pony.skin = "black"
        rig.backend.bones[MODEL] = rig.backend.bones.getValue(MODEL) + "part#saddle/black"
        assertNull(module.equip(rig.pony, player, saddle()))
        assertTrue("visible part#saddle/black true" in rig.backend.journal)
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
        private val backend = FakeBackend(mutableMapOf(MODEL to bones))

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
    @Tag("R-COS-09")
    fun `a removed definition still allows recovery of the original item without a tracker`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.equip(rig.pony, player, saddle()))
        rig.catalog = emptyMap()
        rig.tracker = null
        assertTrue(module.enabled(rig.pony).isEmpty())
        assertTrue(module.worn(rig.pony).getValue("saddle").isEmpty())
        assertTrue(module.unequip(rig.pony, player, "saddle"))
        assertEquals(saddle(), player.inventory.getItem(0))
        assertFalse(module.unequip(rig.pony, player, "saddle"))
    }

    @Test
    @Tag("R-COS-06")
    fun `a sized attachment falls back to the base model and can be removed without a tracker`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.backend.bones.remove(NamespacedId.of("cosmetics/bow_medium"))
        rig.backend.bones.remove(NamespacedId.of("cosmetics/bow_small"))
        rig.backend.bones[NamespacedId.of("cosmetics/bow")] = setOf("ribbon")
        assertNull(module.equip(rig.pony, player, ItemStack(Material.NAME_TAG)))
        assertEquals(listOf("attach cos#head@large cosmetics/bow"), rig.backend.journal)
        rig.tracker = null
        assertTrue(module.unequip(rig.pony, player, "bows"))
        assertEquals(Material.NAME_TAG, player.inventory.getItem(0)?.type)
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
        rig.backend.journal.clear()
        module.onSimulate(turn)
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
