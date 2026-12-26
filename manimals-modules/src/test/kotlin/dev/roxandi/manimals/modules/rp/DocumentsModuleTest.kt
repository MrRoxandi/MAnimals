package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.modules.shared.Guard
import dev.roxandi.manimals.modules.shared.ModuleRig
import org.bukkit.Material
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

class DocumentsModuleTest {
    private val rig = ModuleRig()
    private val owner = rig.server.addPlayer()
    private val buyer = rig.server.addPlayer()
    private val animal = rig.pony
    private val docs =
        DocumentsModule(
            object : dev.roxandi.manimals.api.MAnimals by rig {
                override fun taming(): Taming =
                    object : Taming by rig.taming() {
                        override fun transfer(
                            animal: Animal,
                            previous: UUID,
                            owner: UUID,
                        ): Boolean {
                            if (previous != rig.skinOwner) return false
                            rig.skinOwner = owner
                            AnimalOwnershipTransfer(animal, previous, owner).callEvent()
                            return true
                        }
                    }
            },
            MockBukkit.createMockPlugin(),
            { _, task -> task() },
            { _, task -> task() },
        )

    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `recording an injury while taming is disabled preserves the issued passport`() {
        rig.skinOwner = owner.uniqueId
        val paper = ItemStack(Material.PAPER)
        assertTrue(docs.present(animal, owner, paper))
        val disabled =
            DocumentsModule(
                object : dev.roxandi.manimals.api.MAnimals by rig {
                    override fun taming(): Taming? = null
                },
                MockBukkit.createMockPlugin(),
                { _, task -> task() },
                { _, task -> task() },
            )
        val body = HorseMock(rig.server, animal.id)
        val source = DamageSource.builder(DamageType.FALL).build()
        disabled.hurt(EntityDamageEvent(body, EntityDamageEvent.DamageCause.FALL, source, 1.0))
        assertTrue((rig.data[animal.id] as Passport).entries.single().endsWith("injury FALL"))
        assertTrue(docs.present(animal, buyer, paper))
    }

    @Test
    fun `release with roleplay disabled revokes the seal but keeps the journal`() {
        val cleanup = RpCleanupModule(rig, MockBukkit.createMockPlugin())
        cleanup.onEnable(
            object : dev.roxandi.manimals.api.ContentSnapshot {
                override val revision = 1L
            },
        )
        rig.skinOwner = owner.uniqueId
        val paper = ItemStack(Material.PAPER)
        docs.record(animal, "birth")
        assertTrue(docs.present(animal, owner, paper))
        rig.skinOwner = null
        dev.roxandi.manimals.api
            .AnimalBondChangeEvent(animal, 1.0, 0.0, dev.roxandi.manimals.api.BondReasons.RELEASED)
            .callEvent()
        rig.skinOwner = owner.uniqueId
        cleanup.onDisable()
        assertFalse(docs.present(animal, buyer, paper))
        assertTrue((rig.data[animal.id] as Passport).entries.single().endsWith("birth"))
    }

    @Test
    @Tag("R-RP-04")
    fun `a victory requires a distinct killer and the journal keeps the latest fifty entries`() {
        val body = HorseMock(rig.server, animal.id)
        val fall = DamageSource.builder(DamageType.FALL).build()
        val strike = DamageSource.builder(DamageType.MOB_ATTACK).withCausingEntity(body).build()
        docs.victory(EntityDeathEvent(body, fall, mutableListOf()))
        docs.victory(EntityDeathEvent(body, strike, mutableListOf()))
        assertTrue(rig.data.isEmpty())
        repeat(50) { docs.record(animal, "entry $it") }
        docs.victory(EntityDeathEvent(buyer, strike, mutableListOf()))
        val history = (rig.data[animal.id] as Passport).entries
        assertEquals(50, history.size)
        assertTrue(history.first().endsWith("entry 1"))
        assertTrue(history.last().contains("victory"))
    }

    @Test
    @Tag("R-RP-04")
    fun `only actual injuries are recorded and release invalidates the passport`() {
        rig.skinOwner = owner.uniqueId
        val paper = ItemStack(Material.PAPER)
        assertTrue(docs.present(animal, owner, paper))
        val body = HorseMock(rig.server, animal.id)
        val source = DamageSource.builder(DamageType.FALL).build()
        for (damage in listOf(0.0, 1.0)) {
            docs.hurt(EntityDamageEvent(body, EntityDamageEvent.DamageCause.FALL, source, damage))
        }
        assertTrue((rig.data[animal.id] as Passport).entries.single().endsWith("injury FALL"))
        rig.skinOwner = null
        docs.bond(
            dev.roxandi.manimals.api.AnimalBondChangeEvent(
                animal,
                1.0,
                0.0,
                dev.roxandi.manimals.api.BondReasons.RELEASED,
            ),
        )
        val released = rig.data[animal.id] as Passport
        assertEquals(null, released.serial)
        val container = paper.itemMeta.persistentDataContainer
        PassportData.encode(released, container)
        assertEquals(released, PassportData.decode(1, container))
        rig.skinOwner = owner.uniqueId
        assertFalse(docs.present(animal, buyer, paper))
        assertFalse(docs.present(animal, owner, ItemStack(Material.PAPER, 2)))
    }

    @Test
    @Tag("R-RP-06")
    fun `ordinary lead use is cancelled for strangers only`() {
        rig.mayManage = false
        rig.skinOwner = owner.uniqueId
        val body = HorseMock(rig.server, animal.id)
        rig.bodyOf = body
        for (player in listOf(owner, buyer)) {
            for (hand in listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
                player.inventory.setItem(hand, ItemStack(Material.LEAD))
                val event = PlayerInteractEntityEvent(player, body, hand)
                docs.clicked(event)
                assertEquals(player == buyer, event.isCancelled)
                rig.mayManage = true
                val granted = PlayerInteractEntityEvent(player, body, hand)
                docs.clicked(granted)
                assertFalse(granted.isCancelled)
                rig.mayManage = false
            }
        }
    }

    @Test
    fun `unknown future passport data and incomplete records cannot be redeemed`() {
        val container = ItemStack(Material.PAPER).itemMeta.persistentDataContainer
        for (version in listOf(1, 2)) {
            org.junit.jupiter.api
                .assertThrows<IllegalArgumentException> { PassportData.decode(version, container) }
        }
        container.set(
            PassportData.seal,
            org.bukkit.persistence.PersistentDataType.LIST
                .strings(),
            listOf("invalid"),
        )
        org.junit.jupiter.api
            .assertThrows<IllegalArgumentException> { PassportData.decode(1, container) }
    }

    @Test
    @Tag("R-RP-04")
    fun `a fresh issue revokes the old seal and includes recent life events`() {
        val body = HorseMock(rig.server, animal.id)
        rig.bodyOf = body
        rig.skinOwner = owner.uniqueId
        val first = ItemStack(Material.PAPER)
        assertTrue(docs.present(animal, owner, first))
        docs.born(
            dev.roxandi.manimals.api
                .AnimalBirthEvent(
                    animal,
                    dev.roxandi.manimals.api
                        .Parents(null, null),
                ),
        )
        val event = PlayerInteractEntityEvent(owner, body, EquipmentSlot.HAND)
        owner.inventory.setItemInMainHand(ItemStack(Material.PAPER))
        docs.clicked(event)
        assertFalse(event.isCancelled)
        owner.isSneaking = true
        docs.clicked(event)
        assertTrue(event.isCancelled)
        val paper = owner.inventory.itemInMainHand
        val history = paper.itemMeta.lore().orEmpty()
        assertTrue(history[history.lastIndex - 1].toString().contains("birth"))
        assertTrue(history.last().toString().contains("passport reissued"))
        assertFalse(docs.present(animal, buyer, first))
        assertTrue(docs.present(animal, buyer, paper))
    }

    @Test
    @Tag("R-RP-05")
    fun `only the current passport transfers and copies cannot reclaim the animal`() {
        docs.onEnable(
            object : dev.roxandi.manimals.api.ContentSnapshot {
                override val revision = 1L
            },
        )
        val paper = ItemStack(Material.PAPER)
        assertFalse(docs.present(animal, owner, paper))
        rig.skinOwner = owner.uniqueId
        assertFalse(docs.present(animal, buyer, paper))
        docs.record(animal, "injury")
        assertTrue(docs.present(animal, owner, paper))
        val copy = paper.clone()
        rig.ownershipEnabled = false
        assertFalse(docs.present(animal, buyer, paper))
        rig.ownershipEnabled = true
        assertTrue(docs.present(animal, buyer, paper))
        assertEquals(buyer.uniqueId, rig.skinOwner)
        assertFalse(docs.present(animal, owner, copy))
        val data = rig.data[animal.id] as Passport
        assertEquals(buyer.uniqueId, data.brand)
        assertTrue(data.entries.first().endsWith("injury"))
        assertTrue(data.entries.last().contains(buyer.uniqueId.toString()))
        val container = paper.itemMeta.persistentDataContainer
        PassportData.encode(data, container)
        assertEquals(data, PassportData.decode(1, container))
        docs.onDisable()
    }

    @Test
    @Tag("R-RP-06")
    fun `without an explicit flag nobody may steal and leading never transfers title`() {
        rig.skinOwner = owner.uniqueId
        assertFalse(docs.theft(animal, buyer, buyer.location))
        val guard = Guard(mutableSetOf(ProtectionFlags.THEFT))
        rig.guard = guard
        assertFalse(docs.theft(animal, buyer, buyer.location))
        guard.denied.clear()
        assertTrue(docs.theft(animal, buyer, buyer.location))
        assertEquals(owner.uniqueId, rig.skinOwner)
    }
}
