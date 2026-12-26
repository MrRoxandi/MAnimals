package dev.roxandi.manimals.modules.taming

import dev.roxandi.manimals.api.AgingSpec
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Imprint
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.NeedSpec
import dev.roxandi.manimals.api.Reproduction
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.TamingMethods
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.modules.shared.Reservation
import dev.roxandi.manimals.modules.taming.domain.DAY
import dev.roxandi.manimals.modules.taming.domain.TamingState
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

private val HORSE = NamespacedId.of("horse")
private val HUNGER = NamespacedId.of("hunger")
private val ID = UUID(0, 1)

private class Pet : Animal {
    override var profile = AnimalProfile.LEGACY
    override val id: UUID = ID
    override val species = HORSE
    override val personality = mapOf("docility" to 0.5)
    override val needs = mapOf(HUNGER to 50.0)
}

private class Rig(
    methods: Set<String>,
) : MAnimals,
    AnimalControl,
    Species,
    Animals,
    Reproduction {
    val server = MockBukkit.mock()
    val world = server.addSimpleWorld("farm")
    val body = HorseMock(server, ID).apply { location = Location(world, 0.0, 100.0, 0.0) }
    var data: Any? = null
    var now = 0L
    var hunger = 50.0
    var imprint: Imprint? = null
    var broken = false
    var spec =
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
            cosmeticSlots = emptyMap(),
            maxAttached = null,
            removedGoals = emptySet(),
            aging = AgingSpec(),
            needs = mapOf(HUNGER to NeedSpec(favorite = "minecraft:wheat")),
            taming = methods,
        )

    init {
        server.registerEntity(body)
    }

    val state get() = data as? TamingState
    val animal = Pet()

    var reservation: Reservation? = null

    override fun companions() = reservation

    override fun gameTick() = now

    override fun species(): Species = this

    override fun control(): AnimalControl = this

    override fun animals(): Animals = this

    override fun reproduction(): Reproduction = this

    override fun spawner() = error("not used")

    override fun modules() = error("not used")

    override fun texts(): Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ): String = key
        }

    override fun card() = CardSettings()

    override fun get(entity: Entity): Animal? = animal.takeIf { entity.uniqueId == ID }

    override fun get(id: NamespacedId): CompiledSpecies? = spec.takeIf { it.id == id }

    override fun all() = listOf(spec)

    override fun body(animal: Animal): Mob = body

    override fun needs(animal: Animal): Map<NamespacedId, Double> = mapOf(HUNGER to hunger)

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
    ): T? = if (broken) throw IllegalArgumentException("broken") else data as T?

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        data = value
        return true
    }

    override fun breed(
        first: Animal,
        second: Animal,
        result: (Boolean) -> Unit,
    ) = Unit

    override fun castrate(animal: Animal) = false

    override fun imprint(animal: Animal) = imprint

    override fun hungerMultiplier(animal: Animal) = 1.0
}

@Suppress("DEPRECATION")
private fun blow(
    attacker: Player,
    target: Entity,
    direct: Entity = attacker,
    damage: Double = 1.0,
) = EntityDamageByEntityEvent(
    direct,
    target,
    if (direct == attacker) EntityDamageEvent.DamageCause.ENTITY_ATTACK else EntityDamageEvent.DamageCause.PROJECTILE,
    org.bukkit.damage.DamageSource
        .builder(org.bukkit.damage.DamageType.PLAYER_ATTACK)
        .withCausingEntity(attacker)
        .withDirectEntity(direct)
        .build(),
    damage,
)

private class Bond : Listener {
    val changes = mutableListOf<Pair<Double, String>>()
    var veto = false
    var beforeTame: (AnimalTameEvent) -> Unit = {}

    @EventHandler(priority = EventPriority.HIGHEST)
    fun cancelDamage(event: EntityDamageByEntityEvent) {
        if (veto) event.isCancelled = true
    }

    @EventHandler
    fun changed(event: AnimalBondChangeEvent) {
        changes += event.after to event.reason
    }

    @EventHandler
    fun tame(event: AnimalTameEvent) {
        beforeTame(event)
        if (veto) event.isCancelled = true
    }
}

class TamingModuleTest {
    @Test
    fun `a promotion started during a legacy transfer keeps the original bond`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, listener) = module(rig)
        val owner = UUID(1, 2)
        assertTrue(module.tame(rig.animal, owner, TamingMethods.FEEDING, 30.0))
        listener.beforeTame = { rig.reservation = Reservation() }
        assertFalse(module.transfer(rig.animal, owner, UUID(2, 1)))
        assertEquals(owner, module.owner(rig.animal))
    }

    @Test
    fun `companion reservation excludes concurrent legacy bond writes`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, _) = module(rig)
        val owner = UUID(1, 2)
        val reservation = Reservation()
        rig.reservation = reservation
        assertFalse(module.tame(rig.animal, owner, TamingMethods.FEEDING, 30.0))
        reservation.pending = false
        assertTrue(module.tame(rig.animal, owner, TamingMethods.FEEDING, 30.0))
        reservation.pending = true
        assertFalse(module.transfer(rig.animal, owner, UUID(2, 1)))
        assertFalse(module.abandon(rig.animal))
        assertEquals(owner, module.owner(rig.animal))
        reservation.pending = false
        assertTrue(module.abandon(rig.animal))
    }

    @Test
    @Tag("R-RP-05")
    fun `taming and transfer recheck policy after listeners and preserve a dormant bond`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig)
        val owner = UUID(1, 2)
        val buyer = UUID(2, 3)
        val pet = rig.animal
        val companion = AnimalProfile("pet", setOf("taming", "ownership"), startTrust = 10.0)
        val quiet = AnimalProfile("quiet")
        pet.profile = companion
        bond.beforeTame = { pet.profile = quiet }
        assertFalse(module.tame(pet, owner, TamingMethods.FEEDING, 90.0))
        assertNull(rig.state)
        pet.profile = companion
        bond.beforeTame = {}
        assertTrue(module.tame(pet, owner, TamingMethods.FEEDING, 90.0))
        assertEquals(10.0, module.trust(pet))
        assertFalse(module.hasWildBond(pet))
        bond.beforeTame = { pet.profile = quiet }
        assertFalse(module.transfer(pet, owner, buyer))
        assertFalse(module.transfer(pet, owner, buyer))
        assertNull(module.owner(pet))
        assertFalse(module.hasWildBond(pet))
        assertFalse(module.abandon(pet))
        assertEquals(0.0, module.trust(pet))
        pet.profile = companion
        assertEquals(owner, module.owner(pet))
        assertTrue(module.abandon(pet))
        assertTrue(module.hasWildBond(pet))
    }

    @Test
    fun `only the current owner can transfer and a veto leaves the bond intact`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig)
        val a = UUID(1, 2)
        val b = UUID(2, 3)
        assertFalse(module.transfer(rig.animal, a, b))
        assertTrue(module.tame(rig.animal, a, TamingMethods.FEEDING, 30.0))
        bond.veto = true
        assertFalse(module.transfer(rig.animal, a, b))
        assertEquals(30.0, module.trust(rig.animal))
        bond.veto = false
        assertFalse(module.transfer(rig.animal, a, a))
        assertTrue(module.transfer(rig.animal, a, b))
        assertEquals(b, module.owner(rig.animal))
        assertFalse(module.transfer(rig.animal, a, b))
    }

    @TempDir
    lateinit var folder: Path

    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private fun module(
        rig: Rig,
        config: String? = "taming: { feeding: { base: 1, max: 1 }, breaking: { difficulty: 2 } }",
    ): Pair<TamingModule, Bond> {
        config?.let { Files.writeString(folder.resolve("config.yml"), it) }
        val warnings = mutableListOf<String>()
        val module = TamingModule(rig, MockBukkit.createMockPlugin(), folder) { warnings += it }
        module.onLoad(CoreRegistries())
        module.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        val bond = Bond()
        rig.server.pluginManager.registerEvents(bond, MockBukkit.createMockPlugin())
        return module to bond
    }

    @Test
    @Tag("R-TAME-02")
    fun `feeding the favourite food can tame and other food cannot`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig)
        val player = rig.server.addPlayer()
        assertFalse(module.onInteract(rig.animal, player, ItemStack(Material.APPLE)))
        assertNull(module.owner(rig.animal))
        assertFalse(module.onInteract(rig.animal, player, ItemStack(Material.WHEAT)))
        assertNull(module.owner(rig.animal), "offering a tool cannot award a free feeding roll")
        module.accept(rig.animal, player.uniqueId)
        assertEquals(player.uniqueId, module.owner(rig.animal))
        assertEquals(10.0, module.trust(rig.animal))
        assertEquals(listOf(10.0 to BondReasons.TAMED), bond.changes)
    }

    @Test
    fun `a handler may veto taming and a species must allow the method`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig)
        val id = UUID(5, 5)
        bond.veto = true
        assertFalse(module.tame(rig.animal, id, TamingMethods.FEEDING))
        bond.veto = false
        assertFalse(module.tame(rig.animal, id, TamingMethods.PURCHASE))
        assertTrue(module.tame(rig.animal, id, TamingMethods.FEEDING, 500.0))
        assertEquals(100.0, module.trust(rig.animal))
        assertFalse(module.tame(rig.animal, UUID(6, 6), TamingMethods.FEEDING))
        rig.broken = true
        assertFalse(module.tame(rig.animal, id, TamingMethods.FEEDING))
        assertEquals(0.0, module.trust(rig.animal))
        assertNull(module.owner(rig.animal))
    }

    @Test
    @Tag("R-TAME-03")
    fun `breaking needs repeated empty-handed holds`() {
        val rig = Rig(setOf(TamingMethods.BREAKING))
        val (module, _) = module(rig)
        val player = rig.server.addPlayer()
        assertFalse(module.onInteract(rig.animal, player, ItemStack(Material.APPLE)))
        assertTrue(module.onInteract(rig.animal, player, ItemStack(Material.AIR)))
        assertNull(module.owner(rig.animal))
        rig.now = 10
        assertTrue(module.onInteract(rig.animal, player, ItemStack(Material.AIR)))
        assertEquals(player.uniqueId, module.owner(rig.animal))
    }

    @Test
    @Tag("R-TAME-03")
    fun `switching players starts over even if the first player returns`() {
        val rig = Rig(setOf(TamingMethods.BREAKING))
        val (module, _) = module(rig)
        val first = rig.server.addPlayer()
        val second = rig.server.addPlayer()
        for (player in listOf(first, second, first)) {
            assertTrue(module.onInteract(rig.animal, player, ItemStack.empty()))
            assertNull(module.owner(rig.animal))
            rig.now++
        }
        assertTrue(module.onInteract(rig.animal, first, ItemStack.empty()))
        assertEquals(first.uniqueId, module.owner(rig.animal))
    }

    @Test
    @Tag("R-TAME-03")
    fun `quitting and timeout each interrupt the player's holds`() {
        val rig = Rig(setOf(TamingMethods.BREAKING))
        val (module, _) = module(rig)
        val player = rig.server.addPlayer()
        module.onInteract(rig.animal, player, ItemStack.empty())
        PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED).callEvent()
        rig.now = 1
        module.onInteract(rig.animal, player, ItemStack.empty())
        assertNull(module.owner(rig.animal))
        rig.now = 102
        module.onInteract(rig.animal, player, ItemStack.empty())
        assertNull(module.owner(rig.animal))
        rig.now = 202
        module.onInteract(rig.animal, player, ItemStack.empty())
        assertEquals(player.uniqueId, module.owner(rig.animal))
    }

    @Test
    @Tag("R-TAME-03")
    fun `a full inventory interrupts empty hand breaking without consuming anything`() {
        val rig = Rig(setOf(TamingMethods.BREAKING))
        val (module, _) = module(rig)
        val player = rig.server.addPlayer()
        val inventory = player.inventory
        module.onInteract(rig.animal, player, inventory.itemInMainHand)
        for (slot in inventory.storageContents.indices) inventory.setItem(slot, ItemStack(Material.STONE, 64))
        assertTrue(inventory.storageContents.all { it?.amount == 64 })
        assertFalse(module.onInteract(rig.animal, player, inventory.itemInMainHand))
        assertTrue(inventory.storageContents.all { it?.type == Material.STONE && it.amount == 64 })
        inventory.clear(inventory.heldItemSlot)
        module.onInteract(rig.animal, player, inventory.itemInMainHand)
        assertNull(module.owner(rig.animal))
    }

    @Test
    @Tag("R-TAME-03")
    fun `a veto consumes the attempt and blocks retries for one window`() {
        val rig = Rig(setOf(TamingMethods.BREAKING))
        val (module, bond) = module(rig, "taming: { breaking: { difficulty: 2, window: 1 } }")
        val player = rig.server.addPlayer()
        bond.veto = true
        repeat(2) { assertTrue(module.onInteract(rig.animal, player, ItemStack.empty())) }
        assertNull(module.owner(rig.animal))
        assertTrue(bond.changes.isEmpty())
        bond.veto = false
        rig.now = 19
        repeat(2) { assertTrue(module.onInteract(rig.animal, player, ItemStack.empty())) }
        assertNull(module.owner(rig.animal))
        rig.now = 20
        module.onInteract(rig.animal, player, ItemStack.empty())
        assertNull(module.owner(rig.animal))
        rig.now++
        module.onInteract(rig.animal, player, ItemStack.empty())
        assertEquals(player.uniqueId, module.owner(rig.animal))
        assertEquals(listOf(10.0 to BondReasons.TAMED), bond.changes)
    }

    @Test
    @Tag("R-TAME-03")
    fun `the player must still have an empty hand after the tame event`() {
        val rig = Rig(setOf(TamingMethods.BREAKING))
        val (module, bond) = module(rig)
        val player = rig.server.addPlayer()
        bond.beforeTame = { player.inventory.setItemInMainHand(ItemStack(Material.STONE)) }
        repeat(2) { module.onInteract(rig.animal, player, ItemStack.empty()) }
        assertNull(module.owner(rig.animal))
        assertTrue(bond.changes.isEmpty())
        assertEquals(Material.STONE, player.inventory.itemInMainHand.type)
    }

    @Test
    @Tag("R-TAME-03")
    fun `forgetting the animal discards holds without writing them to its bond`() {
        val rig = Rig(setOf(TamingMethods.BREAKING))
        val (module, _) = module(rig)
        val player = rig.server.addPlayer()
        module.onInteract(rig.animal, player, ItemStack.empty())
        assertNull(rig.data)
        module.onForget(rig.animal)
        module.onInteract(rig.animal, player, ItemStack.empty())
        assertNull(module.owner(rig.animal))
    }

    @Test
    @Tag("R-TAME-03")
    fun `a purchase during the tame event cannot be overwritten by breaking`() {
        val rig = Rig(setOf(TamingMethods.BREAKING, TamingMethods.PURCHASE))
        val (module, bond) = module(rig)
        val player = rig.server.addPlayer()
        val buyer = rig.server.addPlayer()
        bond.beforeTame = {
            if (it.method == TamingMethods.BREAKING) {
                module.tame(rig.animal, buyer.uniqueId, TamingMethods.PURCHASE, 25.0)
            }
        }
        repeat(2) { module.onInteract(rig.animal, player, ItemStack.empty()) }
        assertEquals(buyer.uniqueId, module.owner(rig.animal))
        assertEquals(listOf(25.0 to BondReasons.TAMED), bond.changes)
    }

    @Test
    @Tag("R-TAME-04")
    fun `capture follows the chance of the tool`() {
        val rig = Rig(setOf(TamingMethods.CAPTURE))
        val (module, _) = module(rig)
        val player = rig.server.addPlayer()
        assertFalse(module.capture(rig.animal, player, 1.0, 1.0))
        assertTrue(module.capture(rig.animal, player, 1.0, 0.0))
        assertEquals(player.uniqueId, module.owner(rig.animal))
        module.abandon(rig.animal)
        rig.spec = rig.spec.copy(taming = emptySet())
        assertFalse(module.capture(rig.animal, player, 1.0, 0.0))
    }

    @Test
    @Tag("R-TAME-05")
    fun `an owner's treat adds trust once per cooldown and a blow takes it away`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig)
        val player = rig.server.addPlayer()
        assertEquals(0.0, module.addTrust(rig.animal, 5.0))
        module.tame(rig.animal, player.uniqueId, TamingMethods.FEEDING, 20.0)
        rig.now = 100
        module.accept(rig.animal, player.uniqueId)
        assertEquals(22.0, module.trust(rig.animal))
        module.accept(rig.animal, player.uniqueId)
        assertEquals(22.0, module.trust(rig.animal))
        // A stranger's treat does nothing.
        rig.now += 6_000
        module.accept(rig.animal, rig.server.addPlayer().uniqueId)
        assertEquals(22.0, module.trust(rig.animal))
        module.accept(rig.animal, player.uniqueId)
        assertEquals(24.0, module.trust(rig.animal))
        assertEquals(30.0, module.addTrust(rig.animal, 6.0))
        module.struck(blow(player, rig.body))
        assertEquals(20.0, module.trust(rig.animal))
        module.struck(
            blow(rig.server.addPlayer(), rig.body),
        )
        assertEquals(20.0, module.trust(rig.animal))
        assertEquals(BondReasons.HIT, bond.changes.last().second)
    }

    @Test
    @Tag("R-TAME-05")
    fun `only actual damage counts and the owner is responsible for a projectile`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig)
        val owner = rig.server.addPlayer()
        module.tame(rig.animal, owner.uniqueId, TamingMethods.FEEDING, 30.0)
        rig.now = 42
        blow(owner, rig.body, damage = 0.0).callEvent()
        bond.veto = true
        blow(owner, rig.body).callEvent()
        assertEquals(-1L, rig.state?.lastHit)
        assertEquals(30.0, module.trust(rig.animal))

        bond.veto = false
        val arrow = rig.world.spawnEntity(rig.body.location, EntityType.ARROW)
        blow(owner, rig.body, arrow).callEvent()
        assertEquals(42L, rig.state?.lastHit)
        assertEquals(20.0, module.trust(rig.animal))
        assertEquals(BondReasons.HIT, bond.changes.last().second)
    }

    @Test
    @Tag("R-TAME-05")
    fun `trust falls while the owner is away and a hungry one runs away`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig, "taming: { trust: { flee_chance: 0 } }")
        module.tame(rig.animal, UUID(9, 9), TamingMethods.FEEDING, 50.0)
        rig.hunger = 100.0
        rig.now = 6 * DAY
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        assertEquals(BondReasons.ABSENCE, bond.changes.last().second)
        assertEquals(35.0, module.trust(rig.animal), 1e-9)
        assertEquals(35.0, module.trust(rig.animal))
        module.addTrust(rig.animal, -30.0)
        rig.hunger = 0.0
        rig.now = 9 * DAY
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        assertEquals(0.0, module.trust(rig.animal))
        assertEquals(BondReasons.ABSENCE, bond.changes.last().second)
    }

    @Test
    @Tag("R-TAME-07")
    fun `a fleeing animal becomes wild and keeps being the same animal`() {
        val rig = Rig(setOf(TamingMethods.FEEDING))
        val (module, bond) = module(rig, "taming: { trust: { flee_chance: 1 } }")
        assertFalse(module.hasWildBond(rig.animal))
        module.tame(rig.animal, UUID(9, 9), TamingMethods.FEEDING, 0.0)
        rig.hunger = 0.0
        rig.now = DAY
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        assertNull(module.owner(rig.animal))
        assertEquals(BondReasons.FLED, bond.changes.last().second)
        assertTrue(module.hasWildBond(rig.animal))
        assertFalse(module.abandon(rig.animal))
    }

    @Test
    @Tag("R-TAME-01")
    fun `an imprinted hatchling gets its owner once`() {
        val rig = Rig(setOf(TamingMethods.IMPRINTING))
        rig.imprint = Imprint(UUID(4, 4), 80.0, true)
        val (module, _) = module(rig)
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        assertEquals(UUID(4, 4), module.owner(rig.animal))
        assertEquals(80.0, module.trust(rig.animal))
        assertTrue(module.abandon(rig.animal))
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        assertNull(module.owner(rig.animal))
        module.abandon(rig.animal)
        rig.data = TamingState()
        rig.imprint = Imprint(UUID(4, 4), 80.0, false)
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        assertNull(module.owner(rig.animal))
    }

    @Test
    fun `a species that cannot be tamed and broken data are ignored`() {
        val rig = Rig(emptySet())
        val (module, _) = module(rig, null)
        val player = rig.server.addPlayer()
        assertFalse(module.onInteract(rig.animal, player, ItemStack(Material.WHEAT)))
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        rig.spec = rig.spec.copy(taming = setOf(TamingMethods.FEEDING))
        Files.writeString(folder.resolve("config.yml"), "taming: { feeding: { base: -1 } }")
        module.onReload(
            object : ContentSnapshot {
                override val revision = 2L
            },
        )
        rig.broken = true
        assertFalse(module.hasWildBond(rig.animal))
        assertFalse(module.onInteract(rig.animal, player, ItemStack(Material.WHEAT)))
        module.onSimulate(SimulationTurn(rig.animal, Lod.FULL, 1))
        module.onDisable()
    }
}
