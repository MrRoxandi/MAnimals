package dev.roxandi.manimals.api

import org.bukkit.entity.EntityType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpeciesModelTest {
    @Test
    fun `a species is a value`() {
        val species =
            CompiledSpecies(
                id = NamespacedId.of("horse"),
                name = "Horse",
                body = BodySpec.Vanilla(EntityType.HORSE),
                movement = MovementClass.GROUND,
                stages = listOf(StageSpec("adult", "horse", null, 1.0, 20, true)),
                modules = listOf(NamespacedId.of("needs")),
                animations = mapOf("peck" to "eat"),
                animationFallback = mapOf("run" to "walk"),
                tags = setOf("prey"),
                genes =
                    mapOf(
                        "speed" to GeneSpec.Range(0.1, 0.2, 0.01, false),
                        "color" to GeneSpec.Alleles(listOf("W")),
                    ),
                personality = mapOf("bravery" to 0.4),
                breeds = mapOf("arab" to CompiledBreed("arab", null, mapOf("speed" to 0.15))),
                cosmeticSlots = mapOf("saddle" to CosmeticSlotSpec(2, listOf("cos#saddle"), 1)),
                maxAttached = 5,
                removedGoals = emptySet(),
            )
        assertEquals(species, species.copy())
        assertEquals(null, species.defaultSkin)
        assertEquals(false, species.ownerBound)
        val winter = StageAppearance(textures = "horse_winter")
        val skin = CompiledSkin("winter", stages = mapOf("adult" to winter))
        val dressed = species.copy(skins = mapOf(skin.id to skin), defaultSkin = skin.id, ownerBound = true)
        val selected = dressed.skins.getValue(checkNotNull(dressed.defaultSkin))
        val look = selected.stages.getValue(dressed.stages.single().name)
        assertEquals("horse_winter", look.textures)
        assertEquals(null, look.model)
        assertEquals(null, look.item)
        assertEquals(null, look.scale)
        assertEquals(true, dressed.ownerBound)
        assertEquals(EntityType.HORSE, (species.body as BodySpec.Vanilla).type)
        assertEquals(BodySpec.Carrier(1.0, 2.0), BodySpec.Carrier(1.0, 2.0))
    }
}
