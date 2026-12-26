package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ProtectionFlags
import io.mockk.mockk
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

private class LegacyOwnership : Ownership {
    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = false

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

    override fun limit(player: Player) = 0

    override fun addGroups(provider: AccessGroupProvider) = Unit

    override fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit,
    ) = done(true)
}

class OwnershipApiTest {
    private val entry =
        OwnedAnimal(UUID(1, 1), UUID(2, 2), NamespacedId.of("horse"), "Bella", UUID(3, 3), 1.0, 2.0, 3.0, 4)

    @Test
    fun `safe recall fails closed exactly once even when legacy summon succeeds`() {
        val service: Ownership = LegacyOwnership()
        val player = mockk<Player>()
        val results = mutableListOf<RecallResult>()
        service.recall(entry.id, player) { results += it }
        assertEquals(listOf(RecallResult.UNAVAILABLE), results)
        val legacy = mutableListOf<Boolean>()
        service.summon(entry.id, player) { legacy += it }
        assertEquals(listOf(true), legacy)
        service.summon(entry.id, player)
    }

    @Test
    fun `recall outcomes distinguish movement from policy and execution failures`() {
        assertEquals(
            setOf(
                "RECALLED",
                "UNAVAILABLE",
                "DENIED",
                "LOW_TRUST",
                "WRONG_WORLD",
                "OUT_OF_RANGE",
                "COOLDOWN",
                "BUSY",
                "REGION_DENIED",
                "UNSAFE",
                "CANCELLED",
                "STALE",
                "FAILED",
            ),
            RecallResult.entries.map { it.name }.toSet(),
        )
    }

    @Test
    fun `registration includes distinct flags for pet entry and recall exactly once`() {
        assertEquals("manimals-pet-enter", ProtectionFlags.PET_ENTER)
        assertEquals("manimals-recall", ProtectionFlags.RECALL)
        assertEquals(1, ProtectionFlags.ALL.count { it == ProtectionFlags.PET_ENTER })
        assertEquals(1, ProtectionFlags.ALL.count { it == ProtectionFlags.RECALL })
    }

    @Test
    fun `manual recall exposes immutable actor owner and destination and allows veto`() {
        val animal =
            object : Animal {
                override val id = entry.id
                override val species = entry.species
            }
        val actor = UUID(4, 4)
        val event = AnimalRecallEvent(animal, entry.owner, actor, checkNotNull(entry.world), 1.0, 2.0, 3.0)
        assertSame(AnimalRecallEvent.getHandlerList(), event.handlers)
        assertEquals(entry.owner, event.owner)
        assertEquals(actor, event.player)
        assertEquals(entry.world, event.world)
        assertEquals(listOf(1.0, 2.0, 3.0), listOf(event.x, event.y, event.z))
        event.isCancelled = true
        assertTrue(event.isCancelled)
    }

    @Test
    fun `legacy indexes receive position writes through put`() {
        val entries = mutableMapOf<UUID, OwnedAnimal>()
        val index =
            object : OwnerIndex {
                override fun put(entry: OwnedAnimal) {
                    entries[entry.id] = entry
                }

                override fun remove(animal: UUID) {
                    entries.remove(animal)
                }

                override fun of(owner: UUID) = entries.values.filter { it.owner == owner }

                override fun get(animal: UUID) = entries[animal]
            }
        index.position(entry)
        assertEquals(entry, index.get(entry.id))
    }

    @Test
    fun `an index entry compares by value`() {
        assertEquals(entry, entry.copy())
        assertEquals(entry.hashCode(), entry.copy().hashCode())
        assertNotEquals(entry, entry.copy(name = null))
        assertTrue(entry.toString().contains("Bella"))
        assertEquals(3.0, entry.z)
        assertEquals(4L, entry.component9())
    }

    @Test
    fun `the rights are the six of the rules`() {
        assertEquals(
            listOf("feed", "ride", "milk", "breed", "slaughter", "manage"),
            AccessRights.ALL.toList(),
        )
        assertEquals("feed", AccessRights.FEED)
        assertEquals("ride", AccessRights.RIDE)
        assertEquals("milk", AccessRights.MILK)
        assertEquals("breed", AccessRights.BREED)
        assertEquals("slaughter", AccessRights.SLAUGHTER)
        assertEquals("manage", AccessRights.MANAGE)
    }

    @Test
    fun `services have neither ownership nor an index by default`() {
        val services =
            object : MAnimals {
                override fun animals(): Animals = error("not used")

                override fun species(): Species = error("not used")

                override fun spawner(): Spawner = error("not used")

                override fun modules(): Modules = error("not used")

                override fun control(): AnimalControl = error("not used")

                override fun texts(): Texts = error("not used")

                override fun card(): CardSettings = error("not used")
            }
        assertNull(services.ownership())
        assertNull(services.ownerIndex())
        assertEquals("released", BondReasons.RELEASED)
    }
}
