package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.LootContext
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.UUID

private val CHICKEN = NamespacedId.of("chicken")

private val animal =
    object : Animal {
        override val id: UUID = UUID.randomUUID()
        override val species: NamespacedId = CHICKEN
        override val weight: Double = 0.75
    }

private val species =
    CompiledSpecies(
        id = CHICKEN,
        name = null,
        body = BodySpec.Vanilla(EntityType.CHICKEN),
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
    )

private fun entity(): Entity =
    Proxy.newProxyInstance(Entity::class.java.classLoader, arrayOf(Entity::class.java)) { _, _, _ -> null } as Entity

class DeathCausesTest {
    @Test
    fun `an illness is a cause with its own id`() {
        assertEquals("disease:flu", DeathCauses.disease("flu"))
        assertEquals("starvation", DeathCauses.STARVATION)
        assertEquals("dehydration", DeathCauses.DEHYDRATION)
        assertEquals("old_age", DeathCauses.OLD_AGE)
        assertEquals("predator", DeathCauses.PREDATOR)
        assertEquals("player", DeathCauses.PLAYER)
        assertEquals("environment", DeathCauses.ENVIRONMENT)
        assertEquals("other", DeathCauses.OTHER)
    }
}

class DropTableTest {
    @Test
    fun `a drop table starts empty and a carcass without a disease gives all of it`() {
        val table = DropTable()
        assertEquals(emptyList<DropSpec>(), table.entries)
        assertEquals(1.0, table.diseasedMult)

        val entry = DropSpec(ItemRef("minecraft", "feather"))
        assertEquals(1..1, entry.amount)
        assertEquals(1.0, entry.chance)
        assertEquals(emptySet<String>(), entry.causes)
    }
}

class AnimalDeathEventTest {
    @Test
    fun `a death event carries the animal, the cause, the killer and the place and keeps its cause open`() {
        val where = Location(null, 1.0, 64.0, 2.0)
        val event = AnimalDeathEvent(animal, DeathCauses.PLAYER, null, where)

        assertEquals(animal, event.animal)
        assertEquals(DeathCauses.PLAYER, event.cause)
        assertNull(event.killer)
        assertEquals(where, event.location)
        assertSame(AnimalDeathEvent.HANDLER_LIST, event.handlers)
        assertSame(AnimalDeathEvent.HANDLER_LIST, AnimalDeathEvent.getHandlerList())

        event.cause = DeathCauses.disease("flu")
        assertEquals("disease:flu", event.cause)
    }
}

class LootContextTest {
    @Test
    fun `the context of a loot provider holds the animal and the death`() {
        val body = entity()
        val where = Location(null, 1.0, 64.0, 2.0)
        val context =
            LootContext(
                animal = animal,
                species = species,
                breed = "leghorn",
                weight = 0.75,
                cause = DeathCauses.PREDATOR,
                killer = null,
                entity = body,
                location = where,
                quality = 4,
            )

        assertEquals(animal, context.animal)
        assertEquals(CHICKEN, context.species.id)
        assertEquals("leghorn", context.breed)
        assertEquals(0.75, context.weight)
        assertEquals(DeathCauses.PREDATOR, context.cause)
        assertSame(body, context.entity)
        assertEquals(where, context.location)
        assertEquals(4, context.quality)
        assertTrue(context.copy(quality = null).quality == null)
    }
}
