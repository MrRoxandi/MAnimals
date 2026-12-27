package dev.roxandi.manimals.modules.pet

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.HomeAnchor
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerIndex
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.PetCommandFailure
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.PetCommands
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.modules.shared.RegionPolicy
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

private class Pony(
    override val id: UUID,
) : Animal {
    override var profile = AnimalProfile.LEGACY
    override val species = HORSE
}

private class Rig :
    MAnimals,
    AnimalControl,
    Animals,
    Ownership,
    Taming,
    OwnerIndex {
    var local = true
    val server =
        MockBukkit.mock(
            object : org.mockbukkit.mockbukkit.ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = local
            },
        )
    val world = server.addSimpleWorld("farm")
    val emitted = mutableListOf<Pair<UUID, String>>()
    val orders = mutableListOf<Map<String, Any>>()
    var handlers = PetCommands.ALL.toSet()
    lateinit var validOrder: () -> Boolean
    var trust = 60.0
    var manage = true
    var owner: UUID = server.addPlayer().apply { isOp = true }.uniqueId
    val pony = Pony(UUID(1, 1))
    var homes: Homes? = null
    var policy: RegionPolicy? = RegionPolicy { _, _, _ -> true }

    override fun profiles() = policy

    override fun homes() = homes

    init {
        server.registerEntity(HorseMock(server, UUID(2, 1)).apply { location = Location(world, 0.0, 100.0, 0.0) })
    }

    override fun animals(): Animals = this

    override fun control(): AnimalControl = this

    override fun ownership(): Ownership = this

    override fun taming(): Taming = this

    override fun ownerIndex(): OwnerIndex = this

    override fun species() = error("not used")

    override fun spawner() = error("not used")

    override fun modules() = error("not used")

    override fun texts() = error("not used")

    override fun card() = CardSettings()

    override fun get(entity: Entity): Animal? = pony.takeIf { entity.uniqueId == UUID(2, 1) }

    override fun loaded(id: UUID): Animal? = pony.takeIf { it.id == id }

    override fun handlesPetCommand(
        animal: Animal,
        name: String,
    ) = name in handlers

    override fun enqueuePetCommand(
        animal: Animal,
        name: String,
        valid: () -> Boolean,
    ): PetCommandResult {
        if (name !in handlers) return PetCommandResult.Rejected(PetCommandFailure.UNHANDLED)
        validOrder = valid
        emit(animal, "command", mapOf("name" to name))
        return PetCommandResult.Accepted(UUID(1, 2))
    }

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) {
        emitted += animal.id to event
        if (event == "command") orders += args
    }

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

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) = Unit

    override fun body(animal: Animal): Mob? = server.getEntity(UUID(2, 1)) as? Mob

    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = null

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ) = true

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = manage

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

    override fun owner(animal: Animal): UUID? = owner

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
    ) = trust

    override fun abandon(
        animal: Animal,
        reason: String,
    ) = false

    override fun put(entry: OwnedAnimal) = Unit

    override fun remove(animal: UUID) = Unit

    override fun of(owner: UUID): List<OwnedAnimal> =
        listOf(OwnedAnimal(pony.id, owner, HORSE, null, world.uid, 0.0, 100.0, 0.0, 0))

    override fun get(animal: UUID): OwnedAnimal? = null
}

@Tag("R-TAME-06")
class PetModuleTest {
    @TempDir
    lateinit var folder: Path

    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private fun module(
        rig: Rig,
        config: String? = null,
        warnings: MutableList<String> = mutableListOf(),
        runAsync: (() -> Unit) -> Unit = { it() },
        onAnimal: (UUID, () -> Unit) -> Unit = { _, task -> task() },
    ): PetModule {
        config?.let { Files.writeString(folder.resolve("config.yml"), it) }
        val module = PetModule(rig, MockBukkit.createMockPlugin(), folder, warnings::add, runAsync, onAnimal)
        module.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        return module
    }

    @Test
    fun `region restrictions apply to a manager at admission and dispatch`() {
        val rig = Rig()
        val module = module(rig)
        val manager =
            rig.server
                .addPlayer()
                .apply { isOp = true }
                .uniqueId
        rig.pony.profile = AnimalProfile("companion", setOf("pet"))
        var allowed = true
        rig.policy = RegionPolicy { _, action, at -> allowed && action == ProfileAction.CHANGE && at.blockY == 100 }
        assertTrue(module.command(rig.pony, manager, "follow"))
        assertTrue(rig.validOrder())
        allowed = false
        assertFalse(rig.validOrder())
        assertFalse(module.command(rig.pony, manager, "follow"))
        assertTrue(module.available(rig.pony, manager).isEmpty())
        allowed = true
        rig.local = false
        assertFalse(rig.validOrder())
        rig.local = true
        rig.server.getEntity(UUID(2, 1))?.remove()
        assertFalse(rig.validOrder())
        assertEquals(1, rig.orders.size)
    }

    @Test
    fun `home requires current owner and a replacement at the same place invalidates a queued order`() {
        val rig = Rig()
        val module = module(rig)
        val pet = rig.pony
        pet.profile = AnimalProfile("companion", setOf("pet"), commandTrust = mapOf("home" to 10.0))
        rig.trust = 10.0
        assertFalse("home" in module.available(pet))
        assertFalse(module.command(pet, rig.owner, "home"))
        var home = HomeAnchor(pet.id, rig.owner, rig.world.uid, 5, 65, 8)
        rig.homes =
            object : Homes {
                override fun destination(
                    animal: UUID,
                    actor: UUID,
                ) = home.takeIf {
                    it.animal == animal &&
                        it.owner == actor
                }

                override fun set(
                    animal: UUID,
                    player: Player,
                    region: String?,
                ) = error("unused")

                override fun clear(
                    animal: UUID,
                    player: Player,
                ) = error("unused")
            }
        val manager = UUID(2, 1)
        assertFalse("home" in module.available(pet, manager))
        assertFalse(module.command(pet, manager, "home"))
        assertTrue("home" in module.available(pet))
        assertTrue("home" in module.available(pet, rig.owner))
        assertTrue(module.command(pet, rig.owner, "home"))
        assertTrue(rig.validOrder())
        home = home.copy(assignment = UUID(3, 5))
        assertFalse(rig.validOrder())
        assertTrue(module.command(pet, rig.owner, "home"))
        rig.homes = null
        assertFalse(rig.validOrder())
    }

    @Test
    fun `an owner gives only the commands that the trust allows`() {
        val rig = Rig()
        val module = module(rig)
        assertEquals(setOf("follow", "stay", "sit", "home", "guard"), module.available(rig.pony))
        assertTrue(module.command(rig.pony, rig.owner, "guard"))
        rig.trust = 30.0
        assertEquals(setOf("follow", "stay", "sit"), module.available(rig.pony))
        assertFalse(module.command(rig.pony, rig.owner, "guard"))
        assertTrue(module.command(rig.pony, rig.owner, "sit"))
        assertEquals(listOf(mapOf("name" to "guard"), mapOf("name" to "sit")), rig.orders)
    }

    @Test
    fun `the live handler set intersects trust and management rights`() {
        val rig = Rig()
        val module = module(rig)
        rig.handlers = setOf("guard", "work")
        assertEquals(setOf("guard"), module.available(rig.pony, rig.owner))

        fun rejection(name: String) = (module.submit(rig.pony, rig.owner, name) as PetCommandResult.Rejected).reason

        assertEquals(PetCommandFailure.UNKNOWN, rejection("work"))
        assertEquals(PetCommandFailure.UNHANDLED, rejection("follow"))
        rig.trust = 49.0
        assertEquals(PetCommandFailure.LOW_TRUST, rejection("guard"))
        rig.trust = 60.0
        rig.manage = false
        assertTrue(module.available(rig.pony, rig.owner).isEmpty())
        assertEquals(PetCommandFailure.DENIED, rejection("guard"))
        assertTrue(rig.orders.isEmpty())
    }

    @Test
    fun `command trust is per pet and revocation also invalidates a queued order`() {
        val rig = Rig()
        val module = module(rig)
        rig.trust = 10.0
        rig.pony.profile = AnimalProfile("companion", setOf("pet"), commandTrust = mapOf("follow" to 10.0))
        assertTrue("follow" in module.available(rig.pony, rig.owner))
        assertTrue(module.command(rig.pony, rig.owner, "follow"))
        assertTrue(rig.validOrder())
        rig.pony.profile = AnimalProfile("quiet")
        assertFalse(rig.validOrder())
        assertTrue(module.available(rig.pony).isEmpty())
        assertFalse(module.command(rig.pony, rig.owner, "follow"))
        assertEquals(1, rig.orders.size)
    }

    @Test
    fun `the dispatch check rejects transferred pets revoked access and lost trust`() {
        val rig = Rig()
        val module = module(rig)
        assertTrue(module.command(rig.pony, rig.owner, "follow"))
        assertTrue(rig.validOrder())
        rig.manage = false
        assertFalse(rig.validOrder())
        rig.manage = true
        rig.trust = 19.0
        assertFalse(rig.validOrder())
        rig.trust = 20.0
        rig.owner = UUID(3, 5)
        assertFalse(rig.validOrder())
    }

    @Test
    fun `a stale animal cannot receive an order even when its old permissions allow it`() {
        val rig = Rig()
        val module = module(rig)
        val stale = Pony(UUID(7, 7))
        assertFalse(module.command(stale, rig.owner, "sit"))
        assertTrue(module.available(stale).isEmpty())
        assertTrue(rig.emitted.isEmpty())
    }

    @Test
    fun `an unknown command and a disabled service never emit orders`() {
        val rig = Rig()
        val module = module(rig)
        assertFalse(module.command(rig.pony, rig.owner, "work"))
        module.onDisable()
        assertFalse(module.command(rig.pony, rig.owner, "follow"))
        assertTrue(module.available(rig.pony).isEmpty())
        assertTrue(rig.emitted.isEmpty())
    }

    @Test
    fun `a player without the right to manage gives no command`() {
        val rig = Rig()
        val module = module(rig)
        rig.manage = false
        assertFalse(module.command(rig.pony, UUID(9, 9), "follow"))
        assertEquals(emptyList<Pair<UUID, String>>(), rig.emitted)
    }

    @Test
    fun `the thresholds come from the config and a wrong one keeps its default`() {
        val rig = Rig()
        val warnings = mutableListOf<String>()
        val module = module(rig, "pet: { commands: { guard: 90, follow: lots, sit: 150 } }", warnings)
        assertFalse(module.command(rig.pony, rig.owner, "guard"))
        assertTrue(module.command(rig.pony, rig.owner, "follow"))
        assertEquals(2, warnings.size)
        module.onReload(
            object : ContentSnapshot {
                override val revision = 2L
            },
        )
    }

    @Test
    fun `a delayed owner lookup cannot notify a transferred animal or run after shutdown`() {
        val rig = Rig()
        val reads = ArrayDeque<() -> Unit>()
        val tasks = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = reads::addLast, onAnimal = { _, task -> tasks.addLast(task) })
        val first = rig.server.addPlayer()
        rig.owner = first.uniqueId
        assertTrue(rig.emitted.isEmpty())
        reads.removeFirst()()
        assertTrue(rig.emitted.isEmpty())
        rig.owner = rig.server.addPlayer().uniqueId
        tasks.removeFirst()()
        reads.removeFirst()()
        module.onDisable()
        tasks.removeFirst()()
        assertTrue(rig.emitted.isEmpty())
    }

    @Test
    fun `the animals of a player hear that they came and went`() {
        val rig = Rig()
        val player = rig.server.addPlayer()
        rig.owner = player.uniqueId
        val reads = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = reads::addLast)
        module.joined(PlayerJoinEvent(player, Component.empty()))
        module.left(PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED))
        assertTrue(rig.emitted.isEmpty())
        reads.single()()
        assertEquals(listOf(rig.pony.id to "owner_join", rig.pony.id to "owner_leave"), rig.emitted)
        module.onDisable()
    }
}
