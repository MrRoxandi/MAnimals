package dev.roxandi.manimals.modules.skins

import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.SkinProvider
import dev.roxandi.manimals.api.SkinReasons
import dev.roxandi.manimals.api.StageAppearance
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.modules.shared.HORSE
import dev.roxandi.manimals.modules.shared.MODEL
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.manimals.modules.shared.Pony
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import java.util.UUID

class SkinsModuleTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private fun rig(vararg skins: CompiledSkin): ModuleRig =
        ModuleRig().also { rig ->
            rig.skins = skins.associateBy { it.id }
            rig.backend.bones[MODEL] =
                setOf("part#saddle/leather", "part#armor/iron", "cos#head@large", "cos#ear", "hide#mane")
        }

    private fun module(rig: ModuleRig): SkinsModule = SkinsModule(rig).also { it.onLoad(CoreRegistries()) }

    private fun turn(animal: Pony) = SimulationTurn(animal, Lod.FULL, 1)

    private val black = CompiledSkin("black", "Black")
    private val pinto = CompiledSkin("pinto", null)

    @Test
    @Tag("R-SKIN-02")
    fun `temporary grant survives until expiry and never shortens a permanent grant`() {
        val rig = rig(black, pinto)
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertFalse(module.grantUntil(rig.pony, "missing", 3))
        assertFalse(module.grantUntil(rig.pony, "black", 0))
        assertTrue(module.grantUntil(rig.pony, "black", 3))
        assertTrue(module.grantUntil(rig.pony, "black", 1))
        assertTrue(module.grantUntil(rig.pony, "pinto", 1))
        assertTrue(module.grant(rig.pony, "pinto"))
        assertNull(module.set(rig.pony, player, "black"))
        rig.now = 2
        module.onSimulate(turn(rig.pony))
        assertEquals(setOf("pinto", "black"), module.available(rig.pony, player))
        rig.now = 3
        assertEquals(setOf("pinto"), module.available(rig.pony, player))
        module.onSimulate(turn(rig.pony))
        assertEquals(listOf("black", null), rig.skinned)
    }

    @Test
    fun `a player who owns the coat keeps it when the animal trial ends`() {
        val rig = rig(black)
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.skinOwner = player.uniqueId
        assertTrue(module.grantUntil(rig.pony, "black", 1))
        assertNull(module.set(rig.pony, player, "black"))
        assertTrue(module.grant(player, HORSE, "black"))
        rig.now = 1
        module.onMaterialize(rig.pony)
        assertEquals(listOf("black"), rig.skinned)
    }

    @Test
    fun `disabling skins hides previous grants and blocks new ones`() {
        val rig = rig(black, pinto)
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertTrue(module.grant(rig.pony, "black"))
        rig.pony.profile = AnimalProfile("quiet")
        assertTrue(module.available(rig.pony, player).isEmpty())
        assertFalse(module.grant(rig.pony, "pinto"))
        assertEquals(SkinReasons.NOT_ALLOWED, module.set(rig.pony, player, "black"))
        assertTrue(rig.skinned.isEmpty())
        rig.pony.profile = AnimalProfile.LEGACY
        assertEquals(setOf("black"), module.available(rig.pony, player))
    }

    @Test
    fun `missing ownership cannot authorize changing a skin`() {
        val rig = rig(black)
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.grant(player, HORSE, "black")
        rig.ownershipEnabled = false
        assertEquals(SkinReasons.NOT_ALLOWED, module.set(rig.pony, player, "black"))
    }

    @Test
    @Tag("R-SKIN-03")
    fun `a scale override still inherits the common skin model and its missing tags`() {
        val stages = mapOf("*" to StageAppearance("ghost"), "adult" to StageAppearance(scale = 1.1))
        val rig = rig(CompiledSkin("ghost", stages = stages))
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.grant(player, HORSE, "ghost")
        assertEquals(SkinReasons.TAGS, module.set(rig.pony, player, "ghost"))
        assertTrue(rig.skinned.isEmpty())
    }

    @Test
    @Tag("R-SKIN-03")
    fun `the breed model supplies required tags even when another skin is visible`() {
        val skin = CompiledSkin("winter", stages = mapOf("*" to StageAppearance("winter")))
        val rig = rig(skin)
        val player = rig.server.addPlayer()
        val module = module(rig)
        rig.pony.breed = "pony"
        rig.pony.skin = "previous"
        val pony = CompiledBreed("pony", null, emptyMap(), mapOf("adult" to StageAppearance("pony")))
        rig.breeds = mapOf("pony" to pony)
        rig.backend.bones[NamespacedId.of("pony")] = setOf("seat#driver")
        val winter = NamespacedId.of("winter")
        rig.backend.bones[winter] = rig.backend.bones.getValue(MODEL)
        module.grant(player, HORSE, "winter")
        assertEquals(SkinReasons.TAGS, module.set(rig.pony, player, "winter"))
        rig.backend.bones[winter] = setOf("seat#driver")
        assertNull(module.set(rig.pony, player, "winter"))
    }

    @Test
    @Tag("R-SKIN-02")
    fun `a skin of the player works on any animal of the species`() {
        val rig = rig(black, pinto)
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertEquals(SkinReasons.NOT_OWNED, module.set(rig.pony, player, "black"))
        assertTrue(module.grant(player, HORSE, "black"))
        assertEquals(setOf("black"), module.available(rig.pony, player))
        assertEquals(setOf("black"), module.available(Pony(UUID(9, 9)), player))
        assertNull(module.set(rig.pony, player, "black"))
        assertEquals(listOf<String?>("black"), rig.skinned)
        assertTrue(module.grant(player, NamespacedId.of("pony"), "black"))
        assertTrue(module.grant(player, HORSE, "pinto"))
        assertEquals(setOf("black", "pinto"), module.available(rig.pony, player))
        assertFalse(module.grant(player, HORSE, "red"))
    }

    @Test
    @Tag("R-SKIN-01")
    fun `breed defaults apply only for matching skins`() {
        val rig = rig(black)
        rig.defaultSkin = "by_breed"
        val module = module(rig)
        module.onSimulate(turn(Pony(UUID(2, 1), breed = "other")))
        module.onSimulate(turn(Pony(UUID(2, 2), breed = "black")))
        assertEquals(listOf("black"), rig.skinned)
    }

    @Test
    @Tag("R-SKIN-02")
    fun `default belongs to the animal but only the owner may change a bound skin`() {
        val rig = rig(black, pinto)
        rig.defaultSkin = "black"
        rig.ownerBound = true
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.onSimulate(turn(rig.pony))
        assertEquals(listOf("black"), rig.skinned)
        assertEquals(setOf("black"), module.available(rig.pony, player))
        assertEquals(SkinReasons.NOT_ALLOWED, module.set(rig.pony, player, null))
        rig.skinOwner = player.uniqueId
        assertNull(module.set(rig.pony, player, null))
    }

    @Test
    @Tag("R-SKIN-02")
    fun `a skin of the animal stays with it for whoever owns it`() {
        val rig = rig(black, pinto)
        val module = module(rig)
        val buyer = rig.server.addPlayer("buyer")
        assertTrue(module.grant(rig.pony, "pinto"))
        assertFalse(module.grant(rig.pony, "red"))
        assertEquals(setOf("pinto"), module.available(rig.pony, buyer))
        assertNull(module.set(rig.pony, buyer, "pinto"))
        assertNull(module.set(rig.pony, buyer, null))
        assertEquals(listOf("pinto", null), rig.skinned)
    }

    @Test
    @Tag("R-SKIN-02")
    fun `a provider adds skins from outside`() {
        val rig = rig(black, pinto)
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.addProvider(SkinProvider { _, species -> if (species == HORSE) setOf("pinto") else emptySet() })
        assertEquals(setOf("pinto"), module.available(rig.pony, player))
    }

    @Test
    @Tag("R-SKIN-03")
    fun `a skin and a person who may not manage are refused`() {
        val rig = rig(black)
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.grant(player, HORSE, "black")
        assertEquals(SkinReasons.UNKNOWN, module.set(rig.pony, player, "red"))
        rig.mayManage = false
        assertEquals(SkinReasons.NOT_ALLOWED, module.set(rig.pony, player, "black"))
        assertTrue(rig.skinned.isEmpty())
    }

    @Test
    @Tag("R-SKIN-03")
    fun `a skin model without the tag bones of the base model is refused`() {
        val own = CompiledSkin("ghost", null, stages = mapOf("adult" to StageAppearance(model = "ghost_horse")))
        val rig = rig(own)
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.grant(player, HORSE, "ghost")
        val ghost = NamespacedId.of("ghost_horse")
        assertEquals(SkinReasons.TAGS, module.set(rig.pony, player, "ghost"))
        rig.backend.bones[ghost] = setOf("part#saddle/leather", "part#armor/iron", "cos#head", "cos#ear", "hide#mane")
        assertNull(module.set(rig.pony, player, "ghost"))
        rig.backend.bones[ghost] = setOf("body")
        assertEquals(SkinReasons.TAGS, module.set(rig.pony, player, "ghost"))
        // Without a stage there is no model to compare, so nothing is lost.
        assertNull(module.set(Pony(UUID(3, 3), stage = null), player, "ghost"))
    }

    @Test
    @Tag("R-SKIN-01")
    fun `the rare colour is rolled once and goes to the owned skins`() {
        val sure = CompiledSkin("albino", null, rarity = 1.0)
        val rig = rig(sure)
        val module = module(rig)
        module.onSimulate(turn(rig.pony))
        assertEquals(listOf<String?>("albino"), rig.skinned)
        assertEquals(SkinState(setOf("albino"), true), rig.data[rig.pony.id])
        module.onSimulate(turn(rig.pony))
        assertEquals(1, rig.skinned.size)
    }

    @Test
    @Tag("R-SKIN-01")
    fun `an animal that was not lucky or has a skin already keeps its look`() {
        val never = CompiledSkin("albino", null, rarity = 0.0)
        val rig = rig(never)
        val module = module(rig)
        module.onSimulate(turn(rig.pony))
        assertEquals(SkinState(emptySet(), true), rig.data[rig.pony.id])
        assertTrue(rig.skinned.isEmpty())
        val own = Pony(UUID(2, 2)).also { it.skin = "black" }
        rig.skins = mapOf("albino" to CompiledSkin("albino", null, rarity = 1.0))
        module.onSimulate(turn(own))
        assertTrue(rig.skinned.isEmpty())
        assertEquals(SkinState(setOf("albino"), true), rig.data[own.id])
    }
}
