package dev.roxandi.manimals.core.protection

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ProtectionListenerTest {
    private val place = mockk<Location>()
    private val player = mockk<Player>()
    private val animal = mockk<Entity> { every { location } returns place }
    private val horse = mockk<CompiledSpecies> { every { body } returns BodySpec.Vanilla(EntityType.HORSE) }
    private val denied = mutableSetOf<String>()
    private val guard =
        mockk<ProtectionProvider> {
            every { allowed(any(), any(), any()) } answers { firstArg<String>() !in denied }
        }

    private fun listener(provider: ProtectionProvider? = guard) =
        ProtectionListener({ provider }, { it === animal }, { listOf(horse) })

    private fun hit(by: Entity): EntityDamageByEntityEvent =
        mockk(relaxed = true) {
            every { entity } returns animal
            every { damager } returns by
            var cancelled = false
            every { isCancelled } answers { cancelled }
            every { isCancelled = any() } answers { cancelled = firstArg() }
        }

    private fun spawn(
        type: EntityType,
        reason: SpawnReason,
    ): CreatureSpawnEvent =
        mockk(relaxed = true) {
            every { entityType } returns type
            every { spawnReason } returns reason
            every { location } returns place
            var cancelled = false
            every { isCancelled } answers { cancelled }
            every { isCancelled = any() } answers { cancelled = firstArg() }
        }

    @Test
    @Tag("R-BRG-04")
    fun `a player or the arrow of a player cannot hurt an animal where the damage flag is denied`() {
        denied += ProtectionFlags.DAMAGE
        val direct = hit(player)
        listener().damaged(direct)
        assertTrue(direct.isCancelled)

        val arrow = mockk<Projectile> { every { shooter } returns player }
        val shot = hit(arrow)
        listener().damaged(shot)
        assertTrue(shot.isCancelled)
    }

    @Test
    @Tag("R-BRG-04")
    fun `other damage, other victims, an allowed flag and no provider change nothing`() {
        val mob = hit(mockk<Entity>())
        denied += ProtectionFlags.DAMAGE
        listener().damaged(mob)
        assertFalse(mob.isCancelled)

        val stranger = hit(player)
        every { stranger.entity } returns mockk<Entity>()
        listener().damaged(stranger)
        assertFalse(stranger.isCancelled)

        denied.clear()
        val allowed = hit(player)
        listener().damaged(allowed)
        assertFalse(allowed.isCancelled)

        denied += ProtectionFlags.DAMAGE
        val free = hit(player)
        listener(null).damaged(free)
        assertFalse(free.isCancelled)
    }

    @Test
    @Tag("R-BRG-04")
    fun `a species does not spawn naturally where the wild spawn flag is denied`() {
        denied += ProtectionFlags.WILD_SPAWN
        val natural = spawn(EntityType.HORSE, SpawnReason.NATURAL)
        listener().spawned(natural)
        assertTrue(natural.isCancelled)

        // Another animal, a spawn by a player or a plugin, and a server without the bridge stay as they are.
        listOf(
            spawn(EntityType.COW, SpawnReason.NATURAL),
            spawn(EntityType.HORSE, SpawnReason.CUSTOM),
        ).forEach {
            listener().spawned(it)
            assertFalse(it.isCancelled)
        }
        val free = spawn(EntityType.HORSE, SpawnReason.NATURAL)
        listener(null).spawned(free)
        assertFalse(free.isCancelled)

        denied.clear()
        val allowed = spawn(EntityType.HORSE, SpawnReason.NATURAL)
        listener().spawned(allowed)
        assertFalse(allowed.isCancelled)
        verify { guard.allowed(ProtectionFlags.WILD_SPAWN, place, null) }
    }
}
