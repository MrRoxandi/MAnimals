package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.ProtectionFlags
import io.mockk.mockk
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class OwnershipApiTest {
    @Test
    fun `ready owns an immutable snapshot independent of the source list`() {
        val source = mutableListOf(OwnerRecord(entry, OwnerStatus.ACTIVE, 1))
        val ready = OwnerRead.Ready(source)
        source.clear()
        assertEquals(entry, ready.list.single().entry)
        assertThrows(UnsupportedOperationException::class.java) { (ready.list as MutableList).clear() }
    }

    private val entry =
        OwnedAnimal(UUID(1, 1), UUID(2, 2), NamespacedId.of("horse"), "Bella", UUID(3, 3), 1.0, 2.0, 3.0, 4)

    @Test
    fun `a home identifies one assignment even at identical coordinates`() {
        val world = checkNotNull(entry.world)
        val home = HomeAnchor(entry.id, entry.owner, world, -1, 55, 2)
        assertEquals(entry.id, home.animal)
        assertEquals(entry.owner, home.owner)
        assertEquals(world, home.world)
        assertEquals(listOf(-1, 55, 2), listOf(home.x, home.y, home.z))
        assertNull(home.region)
        assertEquals(home.assignment, home.copy().assignment)
        assertEquals(home, home.copy())
        assertNotEquals(home, HomeAnchor(entry.id, entry.owner, world, -1, 55, 2))
        assertNotEquals(home, home.copy(owner = UUID(6, 6)))
        assertNotEquals(home, home.copy(region = "stable"))
    }

    @Test
    fun `a clinic can identify and veto a configured care request`() {
        val animal =
            object : Animal {
                override val id = entry.id
                override val species = entry.species
            }
        val item = ItemRef("minecraft", "brush")
        val route = InteractionDefinition("town", "sneak", item, "brush", "clinic.care", "head", 25, "rp.brush")
        val event = AnimalInteractionEvent(animal, entry.owner, route, "head")
        assertSame(AnimalInteractionEvent.getHandlerList(), event.handlers)
        assertSame(route, event.definition)
        assertEquals(entry.owner, event.actor)
        assertEquals("head", event.zone)
        assertEquals("head", route.zone)
        assertEquals("town", route.profile)
        assertEquals("sneak", route.gesture)
        assertEquals("clinic.care", route.permission)
        assertEquals("brush", route.action)
        assertEquals(item, route.item)
        assertEquals("rp.brush", route.emote)
        assertEquals(25L, route.cooldownTicks)
        event.isCancelled = true
        assertTrue(event.isCancelled)
        val legacy =
            object : ContentSnapshot {
                override val revision = 1L
            }
        assertTrue(legacy.interactions.isEmpty())
    }

    @Test
    fun `safe recall fails closed exactly once even when legacy summon succeeds`() {
        val service: Ownership = LegacyOwnership(emptyList())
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
        assertTrue(index.available())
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
