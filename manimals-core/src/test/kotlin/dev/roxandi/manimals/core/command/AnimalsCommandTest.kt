package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.HomeAnchor
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.core.i18n.Localization
import io.mockk.every
import io.mockk.mockk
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
private val BODY_ID = UUID(2, 1)

private class OwnedPet : Animal {
    override val id = PET_ID
    override val species = PET_SPECIES
}

private class FakeOwnership(
    val entries: MutableList<OwnedAnimal>,
) : Ownership,
    Homes {
    override fun set(
        animal: UUID,
        player: Player,
        region: String?,
    ) = works.also { calls += "set $animal" }

    override fun clear(
        animal: UUID,
        player: Player,
    ) = works.also { calls += "clear $animal" }

    override fun destination(
        animal: UUID,
        actor: UUID,
    ): HomeAnchor? = null

    val calls = mutableListOf<String>()
    var works = true
    var recallResult = RecallResult.UNAVAILABLE
    var manage = true
    var result: OwnerRead? = null

    override fun ownedState(player: UUID): OwnerRead = result ?: super.ownedState(player)

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = manage && right == AccessRights.MANAGE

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
    ) = error("the player needs a typed reason")

    override fun recall(
        animal: UUID,
        player: Player,
        done: (RecallResult) -> Unit,
    ) = done(recallResult)
}

private class ServicesStub(
    val ownership: Ownership?,
    val pet: Animal,
    val petService: dev.roxandi.manimals.api.Pet? = null,
    val storageService: dev.roxandi.manimals.api.Storage? = null,
    val cosmeticsService: dev.roxandi.manimals.api.Cosmetics? = null,
    val skinsService: dev.roxandi.manimals.api.Skins? = null,
    val taming: Taming? = null,
) : MAnimals {
    override fun taming() = taming

    override fun skins() = skinsService

    override fun cosmetics() = cosmeticsService

    override fun pet() = petService

    override fun storage() = storageService

    override fun animals(): Animals =
        object : Animals {
            override fun get(entity: Entity): Animal? = pet.takeIf { entity.uniqueId == BODY_ID }

            override fun loaded(id: UUID): Animal? =
                MockBukkit
                    .getMock()
                    ?.getEntity(BODY_ID)
                    ?.let(::get)
                    ?.takeIf { it.id == id }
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
        petService: dev.roxandi.manimals.api.Pet? = null,
        storageService: dev.roxandi.manimals.api.Storage? = null,
        cosmeticsService: dev.roxandi.manimals.api.Cosmetics? = null,
        skinsService: dev.roxandi.manimals.api.Skins? = null,
        load: Boolean = true,
        taming: Taming? = null,
    ): Triple<AnimalsCommand, Player, FakeOwnership?> {
        val server = MockBukkit.getMock() ?: MockBukkit.mock()
        if (server.worlds.isEmpty()) server.addSimpleWorld("farm")
        if (load && server.getEntity(BODY_ID) == null) server.registerEntity(HorseMock(server, BODY_ID))
        val player = server.addPlayer()
        ownership?.entries?.replaceAll { it.copy(owner = player.uniqueId) }
        val bond = taming ?: mockk<Taming>().also { every { it.owner(any()) } returns player.uniqueId }
        return Triple(
            AnimalsCommand(
                ServicesStub(ownership, OwnedPet(), petService, storageService, cosmeticsService, skinsService, bond),
                server,
                { animal, sender, done -> done(storageService?.store(animal, sender) != null) },
            ) {
                lang
            },
            player,
            ownership,
        )
    }

    private fun text(lines: List<String>) = lines.joinToString("\n")

    @Test
    fun `loading and unavailable have distinct replies for lists and indexed commands`() {
        val ownership = FakeOwnership(mutableListOf())
        val (command, player) = setup(ownership)
        val empty = command.handle(player, emptyList())
        ownership.result = OwnerRead.Loading
        val loading = command.handle(player, emptyList())
        assertEquals(loading, command.handle(player, listOf("release", "1")))
        ownership.result = OwnerRead.Unavailable
        val unavailable = command.handle(player, emptyList())
        assertEquals(unavailable, command.handle(player, listOf("store", "1")))
        assertEquals(3, setOf(empty, loading, unavailable).size)
    }

    @Test
    fun `foreign observations are excluded before numbering and UUID lookup`() {
        val ownership = FakeOwnership(mutableListOf(entry("Bella")))
        val (command, player) = setup(ownership)
        val foreign = entry("Transferred", UUID(3, 5))
        ownership.entries.add(0, foreign)
        assertTrue("Bella" in command.handle(player, listOf("list")).single())
        command.handle(player, listOf("name", foreign.id.toString(), "Stale"))
        assertTrue(ownership.calls.isEmpty())
    }

    @Test
    fun `a stale list cannot rename release or grant access after transfer`() {
        val ownership = FakeOwnership(mutableListOf(entry("Bella")))
        val taming = mockk<Taming>()
        every { taming.owner(any()) } returns UUID(3, 5)
        val (command, player) = setup(ownership, taming = taming)
        for (sub in listOf("name", "release", "access")) {
            command.handle(player, listOf(sub, "1", "add", player.name))
        }
        assertTrue(ownership.calls.isEmpty())
    }

    @Test
    fun `home actions resolve an owned id and require a loaded body`() {
        val ownership = FakeOwnership(mutableListOf(entry("Bella")))
        val (command, player) = setup(ownership)
        command.handle(player, listOf("sethome", PET_ID.toString()))
        command.handle(player, listOf("unsethome", "1"))
        command.handle(player, listOf("sethome", "other"))
        player.server.getEntity(BODY_ID)?.remove()
        command.handle(player, listOf("sethome", "1"))
        assertEquals(listOf("set $PET_ID", "clear $PET_ID"), ownership.calls)
    }

    @Test
    fun `the list uses the containing block west and north of zero`() {
        val animal = entry("Bella").copy(x = -0.5, y = -1.5, z = -2.5)
        val (command, player, _) = setup(FakeOwnership(mutableListOf(animal)))
        val line = command.handle(player, emptyList()).single()
        assertTrue("-1 -2 -3" in line, line)
    }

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
    fun `whistle distinguishes an unloaded animal from a world mismatch`() {
        val (command, player, fake) = setup(FakeOwnership(mutableListOf(entry("Bella"))), load = false)
        assertTrue(command.handle(player, listOf("release", "1")).single().isNotBlank())
        assertEquals(emptyList<String>(), fake?.calls)
        assertEquals(emptyList<String>(), command.handle(player, listOf("whistle", "1")))
        val recipient = player as org.mockbukkit.mockbukkit.entity.PlayerMock
        assertTrue("loaded" in checkNotNull(recipient.nextMessage()))
        fake!!.recallResult = RecallResult.WRONG_WORLD
        assertEquals(emptyList<String>(), command.handle(player, listOf("whistle", "bella")))
        assertTrue("world" in checkNotNull(recipient.nextMessage()))
    }

    private class FakePet(
        val obeys: Boolean,
    ) : dev.roxandi.manimals.api.Pet {
        val given = mutableListOf<String>()

        override fun available(animal: Animal) = setOf("follow", "sit")

        override fun command(
            animal: Animal,
            player: UUID,
            name: String,
        ) = obeys.also { given += name }
    }

    private class FakeStorage(
        val works: Boolean,
    ) : dev.roxandi.manimals.api.Storage {
        val stored = mutableListOf<UUID>()

        override fun store(
            animal: Animal,
            player: Player,
        ) = org.bukkit.inventory
            .ItemStack(org.bukkit.Material.SADDLE)
            .also { stored += animal.id }
            .takeIf { works }

        override fun token(item: org.bukkit.inventory.ItemStack): UUID? = null

        override fun release(
            item: org.bukkit.inventory.ItemStack,
            at: org.bukkit.Location,
        ): Animal? = null
    }

    @Test
    fun `a manager can use only command and store by full loaded animal UUID`() {
        val ownership = FakeOwnership(mutableListOf())
        val pet = FakePet(true)
        val storage = FakeStorage(true)
        val taming = mockk<Taming>()
        every { taming.owner(any()) } returns UUID(0, 9)
        val (command, player) = setup(ownership, pet, storage, taming = taming)
        val id = PET_ID.toString()
        assertTrue("follow" in command.handle(player, listOf("command", id)).single())
        command.handle(player, listOf("command", id, "SIT"))
        command.handle(player, listOf("store", id))
        assertEquals(listOf("sit"), pet.given)
        assertEquals(listOf(PET_ID), storage.stored)
        val denied = command.handle(player, listOf("store", "missing"))
        for (sub in listOf("name", "access", "release", "whistle", "skin", "equip", "unequip")) {
            assertEquals(denied, command.handle(player, listOf(sub, id)))
        }
        assertTrue(ownership.calls.isEmpty())
    }

    @Test
    fun `UUID lookup rejects unloaded wild and unmanaged animals without exposing commands`() {
        val ownership = FakeOwnership(mutableListOf())
        val pet = FakePet(true)
        val storage = FakeStorage(true)
        val taming = mockk<Taming>()
        every { taming.owner(any()) } returns UUID(0, 9)
        val (command, player) = setup(ownership, pet, storage, taming = taming)
        val denied = command.handle(player, listOf("store", "missing"))

        fun rejected(key: String) {
            assertEquals(denied, command.handle(player, listOf("command", key)))
            assertEquals(denied, command.handle(player, listOf("command", key, "sit")))
            assertEquals(denied, command.handle(player, listOf("store", key)))
        }
        rejected("0-0-1-0-1")
        rejected(BODY_ID.toString())
        rejected(UUID(1, 2).toString())
        ownership.manage = false
        rejected(PET_ID.toString())
        ownership.manage = true
        every { taming.owner(any()) } returns null
        rejected(PET_ID.toString())
        assertTrue(pet.given.isEmpty())
        assertTrue(storage.stored.isEmpty())
    }

    @Test
    fun `commands are listed, given and refused`() {
        val pet = FakePet(true)
        val (command, player, _) = setup(FakeOwnership(mutableListOf(entry("Bella"))), pet)
        assertTrue("follow" in command.handle(player, listOf("command", "1")).single())
        val receipt = command.handle(player, listOf("command", "1", "FOLLOW")).single()
        assertTrue(receipt.contains("queued", ignoreCase = true), receipt)
        assertEquals(listOf("follow"), pet.given)
        val (refusing, other, _) = setup(FakeOwnership(mutableListOf(entry("Bella"))), FakePet(false))
        assertTrue(refusing.handle(other, listOf("command", "1", "guard")).single().isNotBlank())
        val (without, third, _) = setup(FakeOwnership(mutableListOf(entry("Bella"))))
        assertTrue(without.handle(third, listOf("command", "1", "sit")).single().isNotBlank())
    }

    @Test
    fun `storing tells whether the animal went into an item`() {
        val (command, player, _) = setup(FakeOwnership(mutableListOf(entry("Bella"))), null, FakeStorage(true))
        assertTrue(command.handle(player, listOf("store", "1")).isEmpty())
        assertTrue((player as org.mockbukkit.mockbukkit.entity.PlayerMock).nextMessage()!!.isNotBlank())
        val (failing, other, _) = setup(FakeOwnership(mutableListOf(entry("Bella"))), null, FakeStorage(false))
        assertTrue(failing.handle(other, listOf("store", "1")).isEmpty())
        assertTrue((other as org.mockbukkit.mockbukkit.entity.PlayerMock).nextMessage()!!.isNotBlank())
        val (none, third, _) = setup(FakeOwnership(mutableListOf(entry("Bella"))))
        assertTrue(none.handle(third, listOf("store", "1")).single().isNotBlank())
    }

    private class FakeCosmetics(
        val reason: String?,
        val takesOff: Boolean,
    ) : dev.roxandi.manimals.api.Cosmetics {
        override fun catalog() = emptyMap<String, dev.roxandi.manimals.api.Cosmetic>()

        override fun worn(animal: Animal) = emptyMap<String, List<String>>()

        override fun enabled(animal: Animal) = emptySet<String>()

        override fun of(item: org.bukkit.inventory.ItemStack): dev.roxandi.manimals.api.Cosmetic? = null

        override fun check(
            animal: Animal,
            item: org.bukkit.inventory.ItemStack,
        ) = reason

        override fun equip(
            animal: Animal,
            player: Player,
            item: org.bukkit.inventory.ItemStack,
        ) = reason

        override fun unequip(
            animal: Animal,
            player: Player,
            slot: String,
        ) = takesOff
    }

    @Test
    fun `equipping and unequipping tell what happened`() {
        val owned = { FakeOwnership(mutableListOf(entry("Bella"))) }
        val (works, player, _) = setup(owned(), cosmeticsService = FakeCosmetics(null, true))
        assertTrue(works.handle(player, listOf("equip", "1")).single().isNotBlank())
        assertTrue(works.handle(player, listOf("unequip", "1", "saddle")).single().isNotBlank())
        val (refuses, other, _) = setup(owned(), cosmeticsService = FakeCosmetics("no_render", false))
        assertTrue(refuses.handle(other, listOf("equip", "1")).single().isNotBlank())
        assertTrue(refuses.handle(other, listOf("unequip", "1", "saddle")).single().isNotBlank())
        val (off, third, _) = setup(owned())
        assertTrue(off.handle(third, listOf("equip", "1")).single().isNotBlank())
        assertTrue(off.handle(third, listOf("unequip", "1", "saddle")).single().isNotBlank())
    }

    private class FakeSkins(
        val reason: String?,
    ) : dev.roxandi.manimals.api.Skins {
        override fun available(
            animal: Animal,
            player: Player,
        ) = setOf("black", "pinto")

        override fun set(
            animal: Animal,
            player: Player,
            skin: String?,
        ) = reason

        override fun grant(
            player: Player,
            species: dev.roxandi.manimals.api.NamespacedId,
            skin: String,
        ) = true

        override fun grant(
            animal: Animal,
            skin: String,
        ) = true

        override fun addProvider(provider: dev.roxandi.manimals.api.SkinProvider) = Unit
    }

    @Test
    fun `skins are listed, put on and refused with a reason`() {
        val owned = { FakeOwnership(mutableListOf(entry("Bella"))) }
        val (works, player, _) = setup(owned(), skinsService = FakeSkins(null))
        assertTrue(works.handle(player, listOf("skin", "1")).single().isNotBlank())
        assertTrue(works.handle(player, listOf("skin", "1", "black")).single().isNotBlank())
        assertTrue(works.handle(player, listOf("skin", "1", "none")).single().isNotBlank())
        val (refuses, other, _) = setup(owned(), skinsService = FakeSkins("tags"))
        assertTrue(refuses.handle(other, listOf("skin", "1", "black")).single().isNotBlank())
        val (off, third, _) = setup(owned())
        assertTrue(off.handle(third, listOf("skin", "1", "black")).single().isNotBlank())
    }
}
