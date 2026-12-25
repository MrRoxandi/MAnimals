package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.DeathCauses
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.animal.read
import dev.roxandi.manimals.core.animal.with
import dev.roxandi.manimals.modules.shared.ModuleRig
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Item
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

@Tag("R-RP-07")
class RpCleanupModuleTest {
    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `disabled roleplay returns saved cargo once and unregisters at shutdown`() {
        val rig = ModuleRig()
        val player = rig.server.addPlayer()
        val here = Location(rig.world, 40.0, 100.0, 40.0)
        val cargo = ItemStack(Material.WHEAT, 12)
        val pdc = checkNotNull(rig.server.getEntity(rig.pony.id)).persistentDataContainer
        val animal = Individual(rig.pony.id, rig.pony.species, null, 1L, emptyMap())
        val codec = IndividualCodec()
        codec.write(pdc, animal.with(Bags, mapOf(3 to cargo), pdc.adapterContext))
        val cleanup = RpCleanupModule(rig, MockBukkit.createMockPlugin())
        cleanup.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        rig.writeData(rig.pony, Bags, checkNotNull(codec.read(pdc)?.read(Bags)))
        repeat(2) { AnimalDeathEvent(rig.pony, DeathCauses.PLAYER, player, here).callEvent() }
        assertTrue(checkNotNull(rig.readData(rig.pony, Bags)).isEmpty())
        val dropped = rig.world.entities.filterIsInstance<Item>()
        assertEquals(cargo, dropped.single().itemStack)
        cleanup.onDisable()
        rig.writeData(rig.pony, Bags, mapOf(3 to cargo))
        AnimalDeathEvent(rig.pony, DeathCauses.PLAYER, player, here).callEvent()
        assertEquals(cargo, rig.readData(rig.pony, Bags)?.get(3))
    }
}
