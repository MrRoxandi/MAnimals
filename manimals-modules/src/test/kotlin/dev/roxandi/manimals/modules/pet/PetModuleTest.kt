package dev.roxandi.manimals.modules.pet

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerIndex
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.Taming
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
    override val species = HORSE
}

private class Rig :
    MAnimals,
    AnimalControl,
    Animals,
    Ownership,
    Taming,
    OwnerIndex {
    val server = MockBukkit.mock()
    val world = server.addSimpleWorld("farm")
    val emitted = mutableListOf<Pair<UUID, String>>()
    val orders = mutableListOf<Map<String, Any>>()
    var trust = 60.0
    var manage = true
    var owner: UUID = UUID(5, 5)
    val pony = Pony(UUID(1, 1))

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

    override fun body(animal: Animal): Mob? = null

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
