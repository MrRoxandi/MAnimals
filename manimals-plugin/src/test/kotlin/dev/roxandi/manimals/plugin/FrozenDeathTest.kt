package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import org.bukkit.Material
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Item
import org.bukkit.entity.LivingEntity
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.UUID

@Tag("MA-S04")
class FrozenDeathTest {
    private val server =
        MockBukkit.mock(
            object : ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = true
            },
        )
    private val plugin =
        MockBukkit.createMockPlugin("MAnimals").apply {
            val files = dataFolder.resolve("modules").apply { mkdirs() }
            files.resolve("rp-memory.yaml").writeText("enabled: true")
            files.resolve("rp-interactions.yaml").writeText("enabled: true")
        }
    private val core = MAnimalsCore(plugin, goals = GoalController { _, _ -> }, effects = NoEffects)

    @AfterEach
    fun stop() {
        try {
            core.onDisable()
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `a named pack animal keeps its owner and bags until a confirmed death`() {
        val pack = plugin.dataFolder.resolve("packs/farm")
        pack.resolve("species").mkdirs()
        pack.resolve("pack.yml").writeText("id: farm\nversion: 1.0.0")
        pack.resolve("species/pony.yml").writeText("body: {type: HORSE, movement: ground}\ntaming: [feeding]")
        val owner = server.addPlayer().uniqueId
        val ownership = OwnershipModule(core, plugin)
        core.onLoad(
            BuiltinModules.modules(core, plugin.dataFolder.toPath()) + tamingModule(plugin, core) +
                ownership + healthModule(plugin, core, false) + rpModules(plugin, core),
        )
        core.onEnable()
        val world = server.addSimpleWorld("farm")
        val body = world.spawnEntity(world.spawnLocation, EntityType.HORSE) as LivingEntity
        val binder = core.animals() as AnimalBinder
        val pony = Individual(UUID(0, 7), NamespacedId.of("farm", "pony"), null, 1, emptyMap())
        IndividualCodec().write(body.persistentDataContainer, pony)
        binder.bind(body)
        val index = checkNotNull(core.ownerIndex())
        val pedigree = checkNotNull(core.pedigree())
        assertTrue(checkNotNull(core.taming()).tame(pony, owner, "feeding"))
        assertTrue(ownership.rename(pony, "Hazel"))

        fun collection() = (ownership.ownedState(owner) as OwnerRead.Ready).list
        assertEquals(OwnerStatus.ACTIVE, collection().single().status)
        @Suppress("UNCHECKED_CAST")
        val bags = core.registries.moduleData.get(NamespacedId.of("bags")) as ModuleDataCodec<Map<Int, ItemStack>>
        val cargo = ItemStack(Material.WHEAT, 12)
        assertTrue(core.control().writeData(pony, bags, mapOf(3 to cargo)))

        val commands = commands(core, server)
        commands.handle(server.consoleSender, "pack disable farm")
        assertNull(binder.get(body))
        assertEquals(OwnerStatus.UNKNOWN, collection().single().status)
        binder.release(body)
        binder.bind(body)
        val source = DamageSource.builder(DamageType.GENERIC).build()
        EntityDeathEvent(body, source, mutableListOf()).apply { isCancelled = true }.callEvent()
        assertTrue(world.entities.none { it is Item })
        assertTrue(pedigree.journal(pony.id).none { it.kind == JournalKind.DEATH })
        val stale = checkNotNull(index.get(pony.id)).copy(owner = UUID(7, 7), name = "Old")
        index.put(stale)
        commands.handle(server.consoleSender, "pack enable farm")
        assertEquals(pony.id, binder.get(body)?.id)
        assertEquals(owner, core.taming()?.owner(pony))
        assertEquals("Hazel", index.get(pony.id)?.name)
        assertTrue(index.of(stale.owner).isEmpty())
        assertEquals(OwnerStatus.ACTIVE, collection().single().status)
        assertEquals(mapOf(3 to cargo), core.control().readData(pony, bags))

        commands.handle(server.consoleSender, "pack disable farm")
        assertNull(binder.get(body))
        repeat(2) { EntityDeathEvent(body, source, mutableListOf()).callEvent() }
        val dropped = world.entities.filterIsInstance<Item>()
        assertEquals(cargo, dropped.single().itemStack)
        assertEquals(1, pedigree.journal(pony.id).count { it.kind == JournalKind.DEATH })
        assertNull(index.get(pony.id))
        assertTrue(collection().isEmpty())
        assertNull(core.control().body(pony))
        commands.handle(server.consoleSender, "pack enable farm")
        assertNull(binder.get(body))
    }
}
