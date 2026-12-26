package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.ProductSpec
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import dev.roxandi.manimals.modules.products.ProductsModule
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Item
import org.bukkit.entity.LivingEntity
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

    private fun start(ownership: OwnershipModule) {
        val pack = plugin.dataFolder.resolve("packs/farm")
        pack.resolve("species").mkdirs()
        pack.resolve("pack.yml").writeText("id: farm\nversion: 1.0.0")
        pack.resolve("species/pony.yml").writeText("body: {type: HORSE, movement: ground}\ntaming: [feeding]")
        core.onLoad(
            BuiltinModules.modules(core, plugin.dataFolder.toPath()) + tamingModule(plugin, core) +
                ownership + healthModule(plugin, core, false) + rpModules(plugin, core),
        )
        core.onEnable()
    }

    private fun upgrade(
        body: LivingEntity,
        binder: AnimalBinder,
    ) {
        binder.release(body)
        val holder = body.persistentDataContainer
        val key = NamespacedKey("manimals", "individual")
        val old = checkNotNull(holder.get(key, PersistentDataType.TAG_CONTAINER))
        val version = NamespacedKey("manimals", "version")
        val profile = NamespacedKey("manimals", "profile")
        old.remove(profile)
        old.set(version, PersistentDataType.INTEGER, 9)
        holder.set(key, PersistentDataType.TAG_CONTAINER, old)
        binder.bind(body)
        binder.save(body)
        val upgraded = checkNotNull(holder.get(key, PersistentDataType.TAG_CONTAINER))
        assertEquals(10, upgraded.get(version, PersistentDataType.INTEGER))
        assertEquals("legacy", upgraded.get(profile, PersistentDataType.STRING))
    }

    @Test
    fun `the transfer snapshot includes the current product cooldown before removal`() {
        start(OwnershipModule(core, plugin))
        val world = server.addSimpleWorld("farm")
        val body = world.spawnEntity(world.spawnLocation, EntityType.HORSE)
        val binder = core.animals() as AnimalBinder
        val pony = Individual(UUID(0, 4), NamespacedId.of("farm", "pony"), null, 2, emptyMap())
        val codec = IndividualCodec()
        codec.write(body.persistentDataContainer, pony)
        binder.bind(body)
        val products = core.modules().get(NamespacedId.of("products")) as ProductsModule
        val spec = ProductSpec("milk", ItemRef("minecraft", "milk_bucket"), cooldown = 100)
        assertTrue(products.act(pony, spec) != null)
        core.control().save(pony)
        val copy = checkNotNull(codec.read(body.persistentDataContainer))
        binder.release(body)
        val target = world.spawnEntity(world.spawnLocation, EntityType.HORSE)
        codec.write(target.persistentDataContainer, copy)
        binder.bind(target)
        assertEquals(pony.id, binder.loaded(pony.id)?.id)
        assertNull(products.act(pony, spec))
    }

    @Test
    fun `a freeze followed by unload checkpoints a partial product cooldown`() {
        start(OwnershipModule(core, plugin))
        val world = server.addSimpleWorld("farm")
        val body = world.spawnEntity(world.spawnLocation, EntityType.HORSE)
        val binder = core.animals() as AnimalBinder
        val pony = Individual(UUID(0, 3), NamespacedId.of("farm", "pony"), null, 2, emptyMap())
        IndividualCodec().write(body.persistentDataContainer, pony)
        binder.bind(body)
        val products = core.modules().get(NamespacedId.of("products")) as ProductsModule
        val spec = ProductSpec("milk", ItemRef("minecraft", "milk_bucket"), cooldown = 100)
        assertTrue(products.act(pony, spec) != null)
        val file = plugin.dataFolder.resolve("packs/farm/species/pony.yml")
        val source = file.readText()
        file.delete()
        assertFalse(core.reload().failed)
        assertNull(binder.loaded(pony.id))
        binder.release(body)
        file.writeText(source)
        assertFalse(core.reload().failed)
        binder.bind(body)
        assertTrue(NamespacedId.of("products") in checkNotNull(binder.loaded(pony.id)).sections)
        assertNull(products.act(pony, spec))
    }

    @Test
    fun `a missing profile preserves raw cargo and index until terminal cleanup`() {
        val owner = server.addPlayer().uniqueId
        val ownership = OwnershipModule(core, plugin)
        val profiles = plugin.dataFolder.resolve("profiles").apply { mkdirs() }
        val file = profiles.resolve("retired.yml")
        file.writeText("capabilities: {}")
        start(ownership)
        val world = server.addSimpleWorld("farm")
        val body = world.spawnEntity(world.spawnLocation, EntityType.HORSE) as LivingEntity
        val binder = core.animals() as AnimalBinder
        val raw = Individual(UUID(0, 9), NamespacedId.of("farm", "pony"), null, 2, emptyMap())
        IndividualCodec().write(body.persistentDataContainer, raw)
        binder.bind(body)
        val pony = checkNotNull(binder.loaded(raw.id))
        assertTrue(checkNotNull(core.taming()).tame(pony, owner, "feeding"))
        @Suppress("UNCHECKED_CAST")
        val bags = core.registries.moduleData.get(NamespacedId.of("bags")) as ModuleDataCodec<Map<Int, ItemStack>>
        val cargo = ItemStack(Material.WHEAT, 3)
        assertTrue(core.control().writeData(pony, bags, mapOf(1 to cargo)))
        assertTrue(core.profiles().change(pony, "retired"))
        file.delete()
        assertFalse(core.reload().failed)
        binder.release(body)
        binder.bind(body)
        assertNull(binder.loaded(raw.id))
        assertEquals(owner, core.ownerIndex()?.get(raw.id)?.owner)
        assertEquals(mapOf(1 to cargo), core.control().readData(raw, bags))
        assertFalse(core.control().writeData(raw, bags, emptyMap()))
        val source = DamageSource.builder(DamageType.GENERIC).build()
        repeat(2) { EntityDeathEvent(body, source, mutableListOf()).callEvent() }
        assertEquals(
            cargo,
            world.entities
                .filterIsInstance<Item>()
                .single()
                .itemStack,
        )
        assertNull(core.ownerIndex()?.get(raw.id))
    }

    @Test
    fun `a named pack animal keeps its owner and bags until a confirmed death`() {
        val owner = server.addPlayer().uniqueId
        val ownership = OwnershipModule(core, plugin)
        start(ownership)
        val world = server.addSimpleWorld("farm")
        val body = world.spawnEntity(world.spawnLocation, EntityType.HORSE) as LivingEntity
        val binder = core.animals() as AnimalBinder
        val pony = Individual(UUID(0, 7), NamespacedId.of("farm", "pony"), null, 1, emptyMap(), variant = "gray")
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
        upgrade(body, binder)
        assertEquals("gray", binder.loaded(pony.id)?.variant)
        assertEquals(owner, core.taming()?.owner(pony))
        assertEquals(mapOf(3 to cargo), core.control().readData(pony, bags))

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
