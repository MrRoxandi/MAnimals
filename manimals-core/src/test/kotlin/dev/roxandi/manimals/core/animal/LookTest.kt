package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StageAppearance
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.engine.life.StageAge
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val SILKIE =
    CompiledBreed(
        id = "silkie",
        name = "Silkie",
        geneMeans = emptyMap(),
        stages = mapOf("adult" to StageAppearance("silkie", null, 0.9)),
        animations = mapOf("peck" to "peck_feathers"),
        animationFallback = mapOf("run" to "trot"),
    )

private fun chicken(stages: List<StageSpec>) =
    CompiledSpecies(
        id = NamespacedId.of("chicken"),
        name = null,
        body = BodySpec.Vanilla(EntityType.CHICKEN),
        movement = MovementClass.GROUND,
        stages = stages,
        modules = emptyList(),
        animations = mapOf("peck" to "eat"),
        animationFallback = mapOf("run" to "walk"),
        tags = emptySet(),
        genes = emptyMap(),
        personality = emptyMap(),
        breeds = mapOf(SILKIE.id to SILKIE),
        cosmeticSlots = emptyMap(),
        maxAttached = null,
        removedGoals = emptySet(),
    )

class LookTest {
    @Test
    fun `missing role clips use the breed fallback without changing marker keys`() {
        val look =
            Look(
                "bird",
                emptyMap(),
                mapOf("air.glide" to "air.move"),
                1.0,
                roles = mapOf("air.glide" to "soar", "air.move" to "flap", "ground.launch" to "launch"),
            )
        assertEquals("flap", look.playableRoles(setOf("flap"))["air.glide"])
        assertEquals("launch", look.playableRoles(setOf("flap"))["ground.launch"])
        assertEquals(look.roles, look.playableRoles(emptySet()))
    }

    private val chick = StageSpec("baby", "chick", null, 0.6, 1_000, null)
    private val hen = StageSpec("adult", "chicken", null, 1.0, null, null)
    private val species = chicken(listOf(chick, hen))

    @Test
    fun `gene selection uses final alleles and removing a skin restores the breed colour`() {
        val white =
            CompiledSkin("white", gene = "coat=ab", stages = mapOf("adult" to StageAppearance(textures = "snow")))
        val breed = SILKIE.copy(variants = mapOf("white" to white))
        val bird = species.copy(breeds = mapOf(breed.id to breed))
        assertNull(bird.variantFor(breed.id, emptyMap(), 0.0))
        val chosen = bird.variantFor(breed.id, mapOf("coat" to Gene.Alleles("b", "a")), 0.95)
        assertEquals("white", chosen)
        val mask = CompiledSkin("gold", stages = mapOf("adult" to StageAppearance("gold", textures = "gold")))
        val age = StageAge("adult")
        assertEquals("gold", bird.look(breed, age, 1.0, mask, chosen).model)
        val natural = bird.look(breed, age, 1.0, null, chosen)
        assertEquals("snow", natural.textures)
        assertEquals("silkie", natural.model)
        assertEquals(0.9, natural.scale)
    }

    @Test
    @Tag("R-LIFE-02")
    fun `a breed draws its own model, scale and animations over the stage of the species`() {
        assertEquals(
            Look("chicken", mapOf("peck" to "eat"), mapOf("run" to "walk"), 1.0),
            species.look(null, StageAge("adult"), 1.0),
        )

        val silkie = species.look(SILKIE, StageAge("adult"), 1.0)

        assertEquals(
            Look("silkie", mapOf("peck" to "peck_feathers"), mapOf("run" to "trot"), 0.9, pinned = true),
            silkie,
        )
    }

    @Test
    @Tag("R-LIFE-02")
    fun `a breed without a look for the stage keeps the one of the species`() {
        assertEquals(
            Look("chick", mapOf("peck" to "peck_feathers"), mapOf("run" to "trot"), 0.8),
            species.look(SILKIE, StageAge("baby", 500), 0.8),
        )
    }

    @Test
    @Tag("R-GEN-05")
    fun `the size gene scales the model by at most fifteen percent`() {
        assertEquals(1.0, sizeScale(emptyMap()))
        assertEquals(1.1, sizeScale(mapOf("size" to Gene.Number(1.1))))
        assertEquals(1.15, sizeScale(mapOf("size" to Gene.Number(2.0))))
        assertEquals(0.85, sizeScale(mapOf("size" to Gene.Number(0.1))))
        // A pair of alleles is not a size.
        assertEquals(1.0, sizeScale(mapOf("size" to Gene.Alleles("W", "s"))))
    }

    @Test
    @Tag("R-LIFE-01")
    fun `a species without stages has no model`() {
        assertNull(chicken(emptyList()).look(null, null, 1.0).model)
        // The stage an animal is not in any more, or was never in, has no model of its species.
        assertNull(species.look(null, StageAge("juvenile"), 1.0).model)
    }

    @Test
    @Tag("R-SKIN-01")
    fun `a skin changes the whole look before the breed does`() {
        val skin = CompiledSkin("ghost", null, stages = mapOf("adult" to StageAppearance("ghost_hen", null, 1.2)))
        val look = species.look(SILKIE, StageAge("adult"), 1.0, skin)
        assertEquals(
            Look("ghost_hen", mapOf("peck" to "peck_feathers"), mapOf("run" to "trot"), 1.2, pinned = true),
            look,
        )
        val other = CompiledSkin("plain", null)
        assertEquals("silkie", species.look(SILKIE, StageAge("adult"), 1.0, other).model)
        val coat = other.copy(stages = mapOf("adult" to StageAppearance(textures = "winter")))
        val winter = species.look(SILKIE, StageAge("adult"), 1.0, coat)
        assertEquals("silkie", winter.model)
        assertEquals(0.9, winter.scale)
        assertEquals("winter", winter.textures)
    }
}
