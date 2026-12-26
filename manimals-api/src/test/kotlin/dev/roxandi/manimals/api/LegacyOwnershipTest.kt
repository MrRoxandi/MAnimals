package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class LegacyOwnershipTest {
    private val owner = UUID(1, 1)
    private val entry = OwnedAnimal(UUID(2, 2), owner, NamespacedId.of("horse"), "Hazel", null, 0.0, 0.0, 0.0, 7)
    private val animal =
        object : Animal {
            override val id = entry.id
            override val species = entry.species
        }

    @Test
    fun `ownedState wraps only the requested owner's entries as unknown and unversioned`() {
        val second = entry.copy(id = UUID(3, 3), since = 12)
        val ownership = LegacyOwnership(listOf(entry, second))
        val ready = ownership.ownedState(owner) as OwnerRead.Ready
        assertEquals(listOf(entry, second), ready.list.map { it.entry })
        for (record in ready.list) {
            assertEquals(OwnerStatus.UNKNOWN, record.status)
            assertEquals(0L, record.revision)
        }
        val empty = ownership.ownedState(UUID(4, 4)) as OwnerRead.Ready
        assertEquals(emptyList<OwnerRecord>(), empty.list)
    }

    @Test
    fun `getOwned immediately reports unavailable even with cached entries`() {
        val ownership = LegacyOwnership(listOf(entry))
        val result = ownership.getOwned(owner).toCompletableFuture()
        assertSame(OwnerRead.Unavailable, result.getNow(OwnerRead.Loading))
    }

    @Test
    fun `status and revision independently distinguish records for the same animal`() {
        val active = OwnerRecord(entry, OwnerStatus.ACTIVE, 17)
        val snapshot = OwnerRead.Ready(listOf(active))
        val stored = active.copy(status = OwnerStatus.STORED)
        val rebound = active.copy(revision = 18)
        assertNotEquals(active, stored)
        assertNotEquals(active, rebound)
        assertEquals(OwnerStatus.STORED, stored.status)
        assertEquals(18L, rebound.revision)
        assertEquals(OwnerRecord(entry, OwnerStatus.ACTIVE, 17), snapshot.list.single())
    }

    @Test
    fun `legacy taming cannot confirm a wild bond or transfer a missing owner`() {
        val taming = LegacyTaming()
        assertNull(taming.owner(animal))
        assertFalse(taming.hasWildBond(animal))
        assertFalse(taming.transfer(animal, owner, UUID(4, 4)))
    }

    @Test
    fun `legacy abandonment leaves the saved wild bond unconfirmed`() {
        val taming = LegacyTaming()
        assertTrue(taming.tame(animal, owner, TamingMethods.FEEDING))
        assertEquals(owner, taming.owner(animal))
        assertEquals(0.0, taming.trust(animal))
        assertFalse(taming.hasWildBond(animal))
        assertTrue(taming.abandon(animal))
        assertEquals(BondReasons.FLED, taming.reason)
        assertNull(taming.owner(animal))
        assertFalse(taming.hasWildBond(animal))
    }
}

internal class LegacyOwnership(
    private val entries: List<OwnedAnimal>,
) : Ownership {
    override fun owned(player: UUID) = entries.filter { it.owner == player }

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

    override fun limit(player: Player) = 0

    override fun addGroups(provider: AccessGroupProvider) = Unit

    override fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit,
    ) = done(true)
}

private class LegacyTaming : Taming {
    private var player: UUID? = null
    private var trust = 0.0
    var reason: String? = null
        private set

    override fun owner(animal: Animal): UUID? = player

    override fun trust(animal: Animal) = trust

    override fun tame(
        animal: Animal,
        player: UUID,
        method: String,
        trust: Double,
    ): Boolean {
        this.player = player
        this.trust = trust
        return true
    }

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
    ) = 0.0

    override fun abandon(
        animal: Animal,
        reason: String,
    ): Boolean {
        player = null
        this.reason = reason
        return true
    }
}
