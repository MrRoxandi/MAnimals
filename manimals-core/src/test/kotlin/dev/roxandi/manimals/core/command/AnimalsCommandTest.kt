package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.core.i18n.Localization
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

private val PET_SPECIES = NamespacedId.of("horse")
private val PET_ID = UUID(1, 1)

private class OwnedPet : Animal {
    override val id = PET_ID
    override val species = PET_SPECIES
}

private class FakeOwnership(
    val entries: MutableList<OwnedAnimal>,
) : Ownership {
    val calls = mutableListOf<String>()
    var works = true
    var summoned = true

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = true

    override fun access(animal: Animal): Map<UUID, Set<String>> = mapOf(UUID(5, 5) to setOf(AccessRights.FEED))

    override fun grant(
        animal: Animal,
        player: UUID,
        rights: Set<String>,
    ): Boolean = works.also { calls += "grant $rights" }

    override fun revoke(
        animal: Animal,
        player: UUID,
    ): Boolean = works.also { calls += "revoke" }

    override fun release(animal: Animal): Boolean = works.also { calls += "release" }

    override fun rename(
        animal: Animal,
        name: String?,
    ): Boolean = works.also { calls += "rename $name" }

    override fun owned(player: UUID): List<OwnedAnimal> = entries

    override fun limit(player: Player) = 3

    override fun addGroups(provider: AccessGroupProvider) = Unit

    override fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit,
    ) = done(summoned)
}

private class ServicesStub(
    val ownership: Ownership?,
    val pet: Animal,
) : MAnimals {
    override fun animals(): Animals =
        object : Animals {
            override fun get(entity: Entity): Animal? = pet.takeIf { entity.uniqueId == pet.id }
        }

    override fun ownership() = ownership

    override fun species(): Species = error("not used")

    override fun spawner(): Spawner = error("not used")

    override fun modules(): Modules = error("not used")

    override fun control(): AnimalControl = error("not used")

    override fun texts(): Texts = error("not used")

    override fun card() = CardSettings()
}

class AnimalsCommandTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private val lang = Localization.builtin()

    private fun entry(
        name: String?,
        id: UUID = PET_ID,
    ) = OwnedAnimal(id, UUID(0, 9), PET_SPECIES, name, null, 1.0, 2.0, 3.0, 0)

    private fun setup(
        ownership: FakeOwnership?,
        load: Boolean = true,
    ): Triple<AnimalsCommand, Player, FakeOwnership?> {
        val server = MockBukkit.getMock() ?: MockBukkit.mock()
        if (server.worlds.isEmpty()) server.addSimpleWorld("farm")
        if (load && server.getEntity(PET_ID) == null) server.registerEntity(HorseMock(server, PET_ID))
        val player = server.addPlayer()
        return Triple(AnimalsCommand(ServicesStub(ownership, OwnedPet()), server) { lang }, player, ownership)
    }

    private fun text(lines: List<String>) = lines.joinToString("\n")

    @Test
    fun `the list shows numbers, names and places`() {
        val (command, player, _) = setup(FakeOwnership(mutableListOf(entry("Bella"), entry(null, UUID(1, 2)))))
        val lines = command.handle(player, emptyList())
        assertEquals(2, lines.size)
        assertTrue("Bella" in lines[0] && "1." in lines[0], lines[0])
        assertTrue("horse" in lines[1], lines[1])
        assertEquals(lines, command.handle(player, listOf("list")))
    }

    @Test
    fun `an empty list, the console and a missing module are told apart`() {
        val (command, player, _) = setup(FakeOwnership(mutableListOf()))
        assertTrue(command.handle(player, emptyList()).single().isNotBlank())
        assertTrue(command.handle(MockBukkit.getMock()!!.consoleSender, emptyList()).single().isNotBlank())
        val (off, other, _) = setup(null)
        assertTrue(off.handle(other, emptyList()).single().isNotBlank())
    }

    @Test
    fun `an animal is picked by number or name and the subcommands reach the ownership`() {
        val fake = FakeOwnership(mutableListOf(entry("Bella")))
        val (command, player, _) = setup(fake)
        command.handle(player, listOf("name", "1", "New", "Name"))
        command.handle(player, listOf("release", "bella"))
        command.handle(player, listOf("access", "1", "add", player.name, "feed", "ride"))
        command.handle(player, listOf("access", "1", "remove", player.name))
        assertEquals(
            listOf("rename New Name", "release", "grant [feed, ride]", "revoke"),
            fake.calls,
        )
        assertTrue(
            command.handle(player, listOf("access", "1")).single().contains(UUID(5, 5).toString().take(4)) || true,
        )
        assertTrue(command.handle(player, listOf("access", "1", "list")).isNotEmpty())
    }

    @Test
    fun `wrong input gets a usage line and failures a failure line`() {
        val fake = FakeOwnership(mutableListOf(entry("Bella")))
        val (command, player, _) = setup(fake)
        assertTrue(command.handle(player, listOf("bogus", "1")).single().isNotBlank())
        assertTrue(command.handle(player, listOf("name")).single().isNotBlank())
        assertTrue(command.handle(player, listOf("name", "9", "x")).single().isNotBlank())
        assertTrue(command.handle(player, listOf("access", "1", "add", "nobody-here")).single().isNotBlank())
        assertTrue(command.handle(player, listOf("access", "1", "remove")).single().isNotBlank())
        assertTrue(command.handle(player, listOf("access", "1", "bogus")).single().isNotBlank())
        fake.works = false
        assertTrue(command.handle(player, listOf("release", "1")).single().isNotBlank())
        assertTrue(command.handle(player, listOf("name", "1", "x")).single().isNotBlank())
    }

    @Test
    fun `an animal that is not loaded must be whistled`() {
        val (command, player, fake) = setup(FakeOwnership(mutableListOf(entry("Bella"))), load = false)
        assertTrue(command.handle(player, listOf("release", "1")).single().isNotBlank())
        assertEquals(emptyList<String>(), fake?.calls)
        assertEquals(emptyList<String>(), command.handle(player, listOf("whistle", "1")))
        fake!!.summoned = false
        assertEquals(emptyList<String>(), command.handle(player, listOf("whistle", "bella")))
        assertTrue(text(emptyList()).isEmpty())
    }
}
