package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.adapter.inventory.AnimalCard
import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalCommandAccepted
import dev.roxandi.manimals.api.AnimalCommandCompleted
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.CosmeticEffects
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import dev.roxandi.manimals.modules.storage.StorageModule
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.UUID

class FeedingWithoutNeedsTest {
    @Test
    fun `a favorite still tames without changing dormant hunger or weight`() {
        val server =
            MockBukkit.mock(
                object : ServerMock() {
                    override fun isOwnedByCurrentRegion(entity: Entity) = true
                },
            )
        try {
            val plugin = MockBukkit.createMockPlugin("MAnimals")
            val root = plugin.dataFolder
            root.resolve("modules").mkdirs()
            root.resolve("modules/needs.yaml").writeText("enabled: false")
            root.resolve("profiles").mkdirs()
            root.resolve("profiles/test.yml").writeText("capabilities: {simulation: true, needs: true, products: true}")
            root.resolve("config.yml").writeText("taming: {feeding: {base: 1, max: 1}}")
            val core = MAnimalsCore(plugin, goals = GoalController { _, _ -> }, effects = NoEffects)
            core.onLoad(BuiltinModules.modules(core, root.toPath()) + tamingModule(plugin, core))
            core.onEnable()
            try {
                val policy = checkNotNull(core.profiles().resolve("test", NamespacedId.of("cat")))
                assertFalse(policy.allows("needs") || policy.allows("products"))
                assertTrue(policy.allows("simulation"))
                val world = server.addSimpleWorld("farm")
                val body = world.spawnEntity(world.spawnLocation, EntityType.CAT)
                val player = server.addPlayer()
                val needs = mapOf(NamespacedId.of("hunger") to 30.0)
                val cat =
                    Individual(
                        UUID(0, player.uniqueId.mostSignificantBits xor core.gameTick()),
                        NamespacedId.of("cat"),
                        null,
                        1,
                        emptyMap(),
                        needs = needs,
                        weight = 0.6,
                    )
                val codec = IndividualCodec()
                codec.write(body.persistentDataContainer, cat)
                val binder = core.animals() as AnimalBinder
                binder.bind(body)
                player.inventory.setItemInMainHand(ItemStack(Material.SALMON))
                assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
                assertEquals(player.uniqueId, core.taming()?.owner(cat))
                binder.release(body)
                val saved = checkNotNull(codec.read(body.persistentDataContainer))
                assertEquals(needs, saved.needs)
                assertEquals(cat.weight, saved.weight)
            } finally {
                core.onDisable()
            }
        } finally {
            MockBukkit.unmock()
        }
    }
}

@Tag("R-TAME-02")
class HandFeedingTest {
    private val server =
        MockBukkit.mock(
            object : ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = true
            },
        )
    private val plugin = MockBukkit.createMockPlugin("MAnimals")
    private val folder = plugin.dataFolder
    private val core = MAnimalsCore(plugin, goals = GoalController { _, _ -> }, effects = NoEffects)
    private val world = FarmWorld(server).also(server::addWorld)
    private val player = server.addPlayer()
    private var cards = 0
    private val offers = mutableListOf<Material>()
    private val turns = mutableListOf<SimulationTurn>()
    private val database = ArrayDeque<() -> Unit>()

    @BeforeEach
    fun start() {
        player.addAttachment(plugin, "manimals.animals", true)
        folder.mkdirs()
        folder.resolve("config.yml").writeText("taming: {feeding: {base: 1, max: 1}, trust: {start: 18}}")
        val species = folder.resolve("species").apply { mkdirs() }
        species.resolve("pony.yml").writeText(
            """
            body: {type: carrier, movement: ground, hitbox: {width: 1, height: 1}}
            taming: [feeding, breaking]
            needs: {hunger: {diet: ['#grain', '#seeds'], favorite: grain}}
            """.trimIndent(),
        )
        val probe =
            object : AnimalModule {
                override val id = NamespacedId.of("probe")

                override fun onSimulate(turn: SimulationTurn) {
                    turns += turn
                }

                override fun onInteract(
                    animal: Animal,
                    player: Player,
                    item: ItemStack,
                ): Boolean {
                    offers += item.type
                    return false
                }
            }
        core.onLoad(
            BuiltinModules.modules(core, folder.toPath()) + probe + tamingModule(plugin, core) +
                OwnershipModule(core, plugin, runAsync = database::addLast, isFood = core::isFood) +
                petModule(plugin, core) +
                StorageModule(core, plugin, save = { byteArrayOf(1) }, runAsync = database::addLast) +
                AnimalCard(plugin, core, { cards++ }, { _, _ -> cards++ }, { error(it) }),
        )
        core.onEnable()
        database.removeFirst()() // Finish the owner's join query before attempting to tame.
        player.teleport(world.spawnLocation)
        player.gameMode = GameMode.SURVIVAL
    }

    @AfterEach
    fun stop() {
        try {
            core.onDisable()
        } finally {
            MockBukkit.unmock()
        }
    }

    private fun bind(carrier: Boolean): Entity {
        val body = world.spawnEntity(world.spawnLocation, if (carrier) EntityType.PIG else EntityType.CAT)
        val pdc = body.persistentDataContainer
        if (carrier) pdc.set(NamespacedKey("manimals", "carrier"), PersistentDataType.BOOLEAN, true)
        val species = NamespacedId.of(if (carrier) "pony" else "cat")
        // Roll 0.9245 at tick zero: the cat accepts salmon at 50 satisfaction, but would reject it at 70.
        val id = UUID(if (carrier) 1 else 0, player.uniqueId.mostSignificantBits xor 1L)
        val animal = Individual(id, species, null, 1, emptyMap(), mapOf("docility" to 0.5))
        IndividualCodec().write(pdc, animal)
        (core.animals() as AnimalBinder).bind(body)
        core.control().setNeeds(animal, mapOf(NamespacedId.of("hunger") to 30.0))
        return body
    }

    private val visual = "capabilities: {behavior: true}\npolicies: {forage: visual-forage, lod: crowd}"

    private fun profiles(): java.io.File {
        val profiles = folder.resolve("profiles").apply { mkdirs() }
        profiles.resolve("companion.yml").writeText(
            "capabilities: {behavior: true, feeding: true, taming: true, ownership: true, pet: true, card: true}\n" +
                "policies: {damage: safe, start-trust: 10, command-trust: {sit: 10}, " +
                "whistle-trust: 10, summon: same-world-safe}",
        )
        val ambient = profiles.resolve("ambient.yml")
        ambient.writeText(visual)
        profiles.resolve("farm.yml").writeText("capabilities: {simulation: true, needs: true, probe: true}")
        assertFalse(core.reload().failed)
        return ambient
    }

    private fun assertDormant(
        pet: Animal,
        helper: UUID,
    ) {
        val tame = checkNotNull(core.taming())
        val ownership = checkNotNull(core.ownership())
        assertFalse(tame.abandon(pet))
        assertFalse(tame.transfer(pet, player.uniqueId, helper))
        assertFalse(ownership.rename(pet, "Forbidden"))
        assertFalse(ownership.release(pet))
        assertFalse(ownership.revoke(pet, helper))
        assertFalse(ownership.grant(pet, helper, setOf(AccessRights.MANAGE)))
        assertFalse(ownership.can(pet, helper, AccessRights.FEED))
    }

    @Test
    @Tag("MA-S02")
    fun `three cats share biology but only the companion accepts commands and the farm simulates needs`() {
        val ambient = profiles()
        val binder = core.animals() as AnimalBinder
        val cat = NamespacedId.of("cat")
        val policy = core.profiles()

        fun spawn(id: String) = checkNotNull(core.spawner().spawnProfile(cat, world.spawnLocation, id))
        val pet = spawn("companion")
        val bird = spawn("ambient")
        val farm = spawn("farm")
        assertNull(core.spawner().spawnProfile(cat, world.spawnLocation, "missing"))
        val control = core.control()
        val petBody = checkNotNull(control.body(pet))
        val ambientBody = checkNotNull(control.body(bird))
        val hunger = mapOf(NamespacedId.of("hunger") to 40.0)
        listOf(pet, bird, farm).forEach { control.setNeeds(it, hunger) }
        assertEquals(hunger, control.needs(farm))
        assertTrue(control.needs(bird).isEmpty() && control.needs(pet).isEmpty())
        val tame = checkNotNull(core.taming())
        val commands = checkNotNull(core.pet())
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON))
        assertFalse(PlayerInteractEntityEvent(player, ambientBody).callEvent())
        assertEquals(Material.SALMON, player.inventory.itemInMainHand.type)
        assertFalse(tame.tame(bird, player.uniqueId, "feeding"))
        assertTrue(tame.tame(pet, player.uniqueId, "feeding", 2.0))
        assertEquals(10.0, tame.trust(pet))
        val ownership = checkNotNull(core.ownership())
        val helper = UUID(0, 4)
        val rights = setOf(AccessRights.FEED)
        assertTrue(ownership.grant(pet, helper, rights))
        assertTrue("sit" in commands.available(pet, player.uniqueId))
        val ticket = commands.submit(pet, player.uniqueId, "sit") as PetCommandResult.Accepted
        val health = petBody.health
        control.damage(pet, 1.0, "test")
        assertEquals(health, petBody.health)
        player.isSneaking = true
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        PlayerInteractEntityEvent(player, ambientBody).callEvent()
        assertEquals(0, cards)
        assertTrue(offers.isEmpty())
        assertTrue(policy.change(pet, "ambient"))
        assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
        assertFalse(commands.command(pet, player.uniqueId, "sit"))
        assertTrue(commands.available(pet).isEmpty())
        assertDormant(pet, helper)
        binder.release(petBody)
        binder.bind(petBody)
        assertEquals(player.uniqueId, core.ownerIndex()?.get(pet.id)?.owner)
        ambient.delete()
        assertFalse(core.reload().failed)
        assertNull(binder.loaded(pet.id))
        assertEquals("farm", binder.loaded(farm.id)?.profile?.id)
        ambient.writeText(visual)
        assertFalse(core.reload().failed)
        assertTrue(policy.change(checkNotNull(binder.loaded(pet.id)), "companion"))
        assertEquals(player.uniqueId, tame.owner(pet))
        assertEquals(10.0, tame.trust(pet))
        assertEquals(rights, ownership.access(pet)[helper])
    }

    @Test
    fun `disabling cosmetics removes live armor`() {
        folder.resolve("profiles").mkdirs()
        folder.resolve("profiles/plain.yml").writeText("capabilities: {}")
        assertFalse(core.reload().failed)
        val cat = checkNotNull(core.spawner().spawn(NamespacedId.of("cat"), world.spawnLocation))
        val body = checkNotNull(core.control().body(cat))
        body.registerAttribute(Attribute.ARMOR)
        val armor = checkNotNull(body.getAttribute(Attribute.ARMOR))
        val before = armor.value
        core.control().equipment(cat, listOf(CosmeticEffects(armor = 3.0)))
        assertEquals(before + 3.0, armor.value)
        assertTrue(core.profiles().change(cat, "plain"))
        assertEquals(before, armor.value)
    }

    @Test
    fun `reload cannot make a dormant bond eligible for ambient removal`() {
        profiles()
        val cat = NamespacedId.of("cat")
        val pet = checkNotNull(core.spawner().spawnProfile(cat, world.spawnLocation, "companion"))
        val body = checkNotNull(core.control().body(pet))
        val binder = core.animals() as AnimalBinder
        assertTrue(checkNotNull(core.taming()).tame(pet, player.uniqueId, "feeding"))
        val file = folder.resolve("profiles/companion.yml")
        val previous = file.readText()
        file.writeText("lifecycle: ephemeral\ncapabilities: {}")
        assertFalse(core.reload().failed)
        assertNull(binder.loaded(pet.id))
        binder.release(body)
        binder.bind(body)
        assertNull(binder.get(body))
        file.writeText(previous)
        assertFalse(core.reload().failed)
        assertEquals(player.uniqueId, core.taming()?.owner(pet))
    }

    @Test
    fun `companion threshold survives command delivery while only the farm receives simulation`() {
        val events = mutableListOf<Pair<UUID, UUID?>>()
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun accepted(event: AnimalCommandAccepted) {
                    events += event.commandId to event.player
                }

                @EventHandler
                fun completed(event: AnimalCommandCompleted) {
                    events += event.commandId to event.player
                }
            },
            plugin,
        )
        profiles()
        val cat = NamespacedId.of("cat")

        fun spawn(id: String) = checkNotNull(core.spawner().spawnProfile(cat, world.spawnLocation, id))
        val pet = spawn("companion")
        spawn("ambient")
        val farm = spawn("farm")
        assertTrue(checkNotNull(core.taming()).tame(pet, player.uniqueId, "feeding"))
        val commands = checkNotNull(core.pet())
        val ticket = commands.submit(pet, player.uniqueId, "sit") as PetCommandResult.Accepted
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        scheduler.performTicks(20)
        scheduler.waitAsyncTasksFinished()
        assertEquals(PetCommandExecution.EXECUTED, ticket.execution)
        scheduler.performTicks(1)
        assertEquals(List(2) { ticket.commandId to player.uniqueId }, events)
        assertEquals(setOf(farm.id), turns.map { it.animal.id }.toSet())
        assertTrue(core.control().needs(farm).isNotEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun `safe damage and region harm restrictions also apply to Bukkit events`() {
        profiles()
        val cat = NamespacedId.of("cat")
        val source = DamageSource.builder(DamageType.FALL).build()

        fun hurt(animal: Animal): Boolean {
            val body = checkNotNull(core.control().body(animal))
            return EntityDamageEvent(body, EntityDamageEvent.DamageCause.FALL, source, 1.0).callEvent()
        }
        val pet = checkNotNull(core.spawner().spawnProfile(cat, world.spawnLocation, "companion"))
        val farm = checkNotNull(core.spawner().spawnProfile(cat, world.spawnLocation, "farm"))
        assertFalse(hurt(pet))
        assertTrue(hurt(farm))
        core.profiles().restrict { _, action, _ -> action != ProfileAction.HARM }.use { assertFalse(hurt(farm)) }
    }

    @Test
    fun `paused offline companion stops pending orders even near another player`() {
        val profiles = folder.resolve("profiles").apply { mkdirs() }
        java.io.File("../docs/configuration/profiles/companion.yml").copyTo(profiles.resolve("companion.yml"))
        assertFalse(core.reload().failed)
        val pet = checkNotNull(core.spawner().spawnProfile(NamespacedId.of("cat"), world.spawnLocation, "companion"))
        assertTrue(checkNotNull(core.taming()).tame(pet, player.uniqueId, "feeding"))
        val commands = checkNotNull(core.pet())
        val ticket = commands.submit(pet, player.uniqueId, "sit") as PetCommandResult.Accepted
        server.addPlayer().teleport(world.spawnLocation)
        assertTrue(player.disconnect())
        (core.animals() as AnimalBinder).think(1)
        assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
        assertTrue(commands.available(pet).isEmpty())
    }

    @Test
    @Tag("MA-S02")
    fun `only the owner gets full detail at distance and offline pets skip loaded turns`() {
        folder.resolve("profiles").mkdirs()
        folder.resolve("profiles/paused.yml").writeText(
            "capabilities: {simulation: true, probe: true, ownership: true, taming: true}\n" +
                "policies: {lod: owner, offline-simulation: paused}",
        )
        assertFalse(core.reload().failed)
        val cat = NamespacedId.of("cat")
        val pet = checkNotNull(core.spawner().spawnProfile(cat, world.spawnLocation, "paused"))
        val wild = checkNotNull(core.spawner().spawnProfile(cat, world.spawnLocation, "paused"))
        assertTrue(checkNotNull(core.taming()).tame(pet, player.uniqueId, "feeding"))
        player.teleport(world.spawnLocation.clone().add(48.0, 0.0, 0.0))
        val binder = core.animals() as AnimalBinder
        // The budget may defer the second animal on a cold JVM.
        for (tick in 1L..20L) binder.think(tick)
        assertEquals(setOf(pet.id, wild.id), turns.map { it.animal.id }.toSet())
        assertEquals(Lod.FULL, turns.first { it.animal.id == pet.id }.lod)
        assertEquals(Lod.SIMPLE, turns.first { it.animal.id == wild.id }.lod)
        server.addPlayer().teleport(world.spawnLocation)
        assertTrue(player.disconnect())
        turns.clear()
        for (tick in 21L..40L) binder.think(tick)
        assertEquals(setOf(wild.id), turns.map { it.animal.id }.toSet())
    }

    @Test
    @Tag("MA-S02")
    fun `sample profiles apply only on request and restrictions veto spawn and changes before publication`() {
        val profiles = folder.resolve("profiles").apply { mkdirs() }
        for (name in listOf("ambient", "farm", "companion")) {
            java.io.File("../docs/configuration/profiles/$name.yml").copyTo(profiles.resolve("$name.yml"))
        }
        assertFalse(core.reload().failed)
        val cat = NamespacedId.of("cat")
        val policy = core.profiles()
        val at = world.spawnLocation
        val changes = mutableListOf<AnimalProfileChanged>()
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun changed(event: AnimalProfileChanged) {
                    changes += event
                }
            },
            plugin,
        )
        val old = checkNotNull(core.spawner().spawn(cat, at))
        assertEquals("legacy", old.profile.id)
        assertFalse(policy.change(old, "ambient"))
        policy.restrict { _, action, _ -> action != ProfileAction.CHANGE && action != ProfileAction.SPAWN }.use {
            assertNull(core.spawner().spawnProfile(cat, at, "companion"))
            assertFalse(policy.change(old, "companion"))
        }
        val ambient = checkNotNull(core.spawner().spawnProfile(cat, at, "ambient"))
        assertFalse(ambient.profile.allows("taming"))
        assertTrue(policy.change(ambient, "companion"))
        assertFalse(policy.change(ambient, "farm"))
        val pet = checkNotNull(core.animals().loaded(ambient.id))
        assertTrue(checkNotNull(core.taming()).tame(pet, player.uniqueId, "feeding"))
        val commands = checkNotNull(core.pet())
        assertTrue("follow" in commands.available(pet, player.uniqueId))
        val ticket = commands.submit(pet, player.uniqueId, "follow") as PetCommandResult.Accepted
        profiles.resolve("companion.yml").writeText("capabilities: {pet: true}")
        assertTrue(core.reload().failed)
        assertEquals(PetCommandExecution.PENDING, ticket.execution)
        assertTrue(pet.profile === core.animals().loaded(pet.id)?.profile)
        profiles.resolve("companion.yml").writeText("capabilities: {behavior: true}")
        assertFalse(core.reload().failed)
        assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
        assertTrue(commands.available(pet).isEmpty())
        assertEquals(player.uniqueId, core.ownerIndex()?.get(pet.id)?.owner)
        assertEquals(ambient.id, changes.single().id)
        assertEquals("companion", changes.single().current.id)
    }

    @Test
    fun `only a confirmed wild bond clears stale ownership on rebind`() {
        val body = bind(false)
        val binder = core.animals() as AnimalBinder
        val cat = checkNotNull(binder.get(body))
        val ownership = checkNotNull(core.ownership())
        val index = checkNotNull(core.ownerIndex())
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        val stale = checkNotNull(index.get(cat.id))
        assertTrue(ownership.release(cat))
        binder.release(body)
        index.put(stale)
        assertEquals(stale, index.get(cat.id))
        binder.bind(body)
        assertNull(index.get(cat.id))
        assertNull(core.taming()?.owner(cat))
    }

    @Test
    fun `store command rejects a stale bond snapshot and accepts a fresh one`() {
        val body = bind(false)
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        val commands = commands(core, server)
        val args = listOf("store", "1")
        assertTrue(commands.animals(player, args).isEmpty())
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        database.removeFirst()()
        assertFalse(body.isDead)
        database.removeFirst()()
        assertTrue(commands.animals(player, args).isEmpty())
        checkNotNull(MockBukkit.getMock()).scheduler.performTicks(1)
        database.removeFirst()()
        assertTrue(body.isDead)
        assertTrue(player.inventory.contains(Material.SADDLE))
        val collection = checkNotNull(core.ownership()).ownedState(player.uniqueId) as OwnerRead.Ready
        assertEquals(OwnerStatus.STORED, collection.list.single().status)
    }

    @Test
    fun `a trusted tame animal without a behavior cannot take pet commands`() {
        val body = bind(true)
        val pony = checkNotNull(core.animals().get(body))
        val taming = checkNotNull(core.taming())
        assertTrue(taming.tame(pony, player.uniqueId, "feeding", 100.0))
        val pet = checkNotNull(core.pet())
        assertTrue(pet.available(pony).isEmpty())
        assertFalse(pet.command(pony, player.uniqueId, "sit"))
    }

    @Test
    fun `only accepted salmon tames the starter cat and a later treat unlocks commands`() {
        val body = bind(false)
        val cat = checkNotNull(core.animals().get(body))
        val taming = checkNotNull(core.taming())
        val pet = checkNotNull(core.pet())
        player.inventory.setItemInMainHand(ItemStack(Material.COD))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertNull(taming.owner(cat))
        assertEquals(50.0, core.control().needs(cat)[NamespacedId.of("hunger")])
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON))
        PlayerInteractEntityEvent(player, body).apply { isCancelled = true }.callEvent()
        assertNull(taming.owner(cat))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertTrue(player.inventory.itemInMainHand.type.isAir)
        assertEquals(70.0, core.control().needs(cat)[NamespacedId.of("hunger")])
        assertEquals(player.uniqueId, taming.owner(cat))
        val owned = checkNotNull(core.ownership()).owned(player.uniqueId)
        assertEquals(cat.id, owned.single().id)
        assertEquals(18.0, taming.trust(cat))
        assertFalse(pet.command(cat, player.uniqueId, "sit"))

        player.inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        repeat(2) { PlayerInteractEntityEvent(player, body).callEvent() }
        assertEquals(20.0, taming.trust(cat))
        assertTrue(pet.command(cat, player.uniqueId, "sit"))
        assertTrue(offers.isEmpty())
    }

    @Test
    @Tag("R-TAME-03")
    fun `accepted ordinary food interrupts breaking without a taming roll or trust gain`() {
        val body = bind(true)
        val pony = checkNotNull(core.animals().get(body))
        val taming = checkNotNull(core.taming())

        fun click() = assertFalse(PlayerInteractEntityEvent(player, body).callEvent())

        click()
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT_SEEDS))
        click()
        assertTrue(player.inventory.itemInMainHand.type.isAir)
        assertEquals(50.0, core.control().needs(pony)[NamespacedId.of("hunger")])
        assertEquals(listOf(Material.AIR), offers)
        assertNull(taming.owner(pony))
        repeat(2) { click() }
        assertNull(taming.owner(pony))
        click()
        assertEquals(player.uniqueId, taming.owner(pony))

        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT_SEEDS))
        click()
        assertEquals(18.0, taming.trust(pony))
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT))
        click()
        assertEquals(20.0, taming.trust(pony))
    }

    @Test
    fun `feeding a carrier never offers a tool or empty hand and respects cancellation`() {
        val body = bind(true)
        val pony = checkNotNull(core.animals().get(body))
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT, 2))
        PlayerInteractEntityEvent(player, body).apply { isCancelled = true }.callEvent()
        PlayerInteractAtEntityEvent(player, body, Vector()).callEvent()
        PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND).callEvent()
        assertEquals(2, player.inventory.itemInMainHand.amount)
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertEquals(1, player.inventory.itemInMainHand.amount)
        assertEquals(player.uniqueId, core.taming()?.owner(pony))
        assertEquals(18.0, core.taming()?.trust(pony))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertTrue(player.inventory.itemInMainHand.type.isAir)
        assertEquals(20.0, core.taming()?.trust(pony))
        assertTrue(offers.isEmpty())
        PlayerInteractEntityEvent(player, body).callEvent()
        assertEquals(listOf(Material.AIR), offers)
    }

    @Test
    fun `sneaking opens the card only for an originally empty hand or spyglass`() {
        player.isSneaking = true
        for (carrier in listOf(false, true)) {
            val body = bind(carrier)
            cards = 0
            player.inventory.setItemInMainHand(ItemStack(if (carrier) Material.WHEAT else Material.SALMON, 2))
            repeat(2) { PlayerInteractEntityEvent(player, body).callEvent() }
            assertTrue(player.inventory.itemInMainHand.type.isAir)
            assertEquals(0, cards)
            PlayerInteractEntityEvent(player, body).callEvent()
            assertEquals(1, cards)
            player.inventory.setItemInMainHand(ItemStack(Material.SPYGLASS))
            PlayerInteractEntityEvent(player, body).callEvent()
            assertEquals(2, cards)
        }
    }
}
