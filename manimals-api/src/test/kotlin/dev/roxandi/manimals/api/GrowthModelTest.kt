package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import org.bukkit.Color
import org.bukkit.entity.Entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/** A backend that cannot draw anything: the defaults of [ModelBackend] are what a test needs of it. */
private object DeafBackend : ModelBackend {
    override fun spawnTracker(
        entity: Entity,
        model: NamespacedId,
    ): ModelTracker? = null

    override fun removeTracker(entity: Entity) = Unit

    override fun playAnimation(
        tracker: ModelTracker,
        name: String,
        mode: AnimationMode,
    ) = Unit

    override fun stopAnimation(tracker: ModelTracker) = Unit

    override fun setTint(
        tracker: ModelTracker,
        bone: String,
        color: Color?,
    ) = Unit

    override fun setPartVisible(
        tracker: ModelTracker,
        bone: String,
        visible: Boolean,
    ) = Unit

    override fun boneWorldTransform(
        tracker: ModelTracker,
        bone: String,
    ): ModelTransform? = null

    override fun attach(
        tracker: ModelTracker,
        boneTag: String,
        model: NamespacedId,
        fit: ModelTransform,
    ) = Unit

    override fun detach(
        tracker: ModelTracker,
        boneTag: String,
    ) = Unit

    override fun listBones(model: NamespacedId): Set<String> = emptySet()

    override fun listAnimations(model: NamespacedId): Map<String, Long> = emptyMap()
}

class GrowthModelTest {
    @Test
    fun `only ready assets and vanilla fallback permit admission`() {
        assertEquals(false, DeafBackend.hasModel(NamespacedId.of("absent")))
        assertEquals(listOf(ModelStatus.READY, ModelStatus.VANILLA), ModelStatus.entries.filter { it.available })
    }

    @Test
    fun `a backend without texture support still plays the base idle in a loop`() {
        var played: AnimationMode? = null
        val backend =
            object : ModelBackend by DeafBackend {
                override fun playAnimation(
                    tracker: ModelTracker,
                    name: String,
                    mode: AnimationMode,
                ) {
                    played = mode
                }
            }
        val tracker = object : ModelTracker {}
        backend.refreshViewers(tracker) { error("no viewer support") }
        backend.setTextures(tracker, NamespacedId.of("pinto"))
        backend.playAnimation(tracker, "idle")
        assertEquals(AnimationMode.LOOP, played)
    }

    @Test
    fun `a stage carries its behavior templates`() {
        val stage = StageSpec("baby", "chick", "minecraft:egg", 0.6, 1_000, true, listOf("young"))

        assertEquals(listOf("young"), stage.behaviorTemplates)
        assertEquals(emptyList<String>(), stage.copy(behaviorTemplates = emptyList()).behaviorTemplates)
    }

    @Test
    fun `a breed may keep a look of its own over the stages of its species`() {
        val breed =
            CompiledBreed(
                id = "silkie",
                name = null,
                geneMeans = mapOf("yield" to 0.7),
                stages = mapOf("adult" to StageAppearance("silkie", "minecraft:egg", 0.9)),
                animations = mapOf("peck" to "peck_feathers"),
                animationFallback = mapOf("run" to "trot"),
            )

        assertEquals(StageAppearance(model = "silkie", scale = 0.9), breed.stages.getValue("adult").copy(item = null))
        assertEquals(mapOf("peck" to "peck_feathers"), breed.animations)
        assertEquals(mapOf("run" to "trot"), breed.animationFallback)
        assertEquals(emptyMap<String, StageAppearance>(), CompiledBreed("arab", null, emptyMap()).stages)
    }

    @Test
    fun `the growth and the aging of a species are off without a section`() {
        assertEquals(GrowthSpec(), GrowthSpec(feedBonus = null, maxBonusPerDay = 0))
        assertEquals(GrowthSpec(feedBonus = 600, maxBonusPerDay = 1_000), GrowthSpec(600, 1_000))
        assertEquals(AgingSpec(), AgingSpec(1.0, 1.0, 1.0))
        assertEquals(AgingSpec(0.5, 0.8, 0.0), AgingSpec(productivity = 0.5, speed = 0.8, fertility = 0.0))
    }

    @Test
    fun `an animal without a stage and a backend that cannot scale have a default`() {
        val animal =
            object : Animal {
                override val id: UUID = UUID(1, 2)
                override val species: NamespacedId = NamespacedId.of("horse")
            }
        assertNull(animal.stage)

        // The default of setScale touches nothing: an old backend that cannot scale a model still works.
        DeafBackend.setScale(object : ModelTracker {}, 0.5)
        assertNull(StageAppearance(model = "horse").textures)
        assertEquals(Vec3.ZERO, ModelTransform().offset)
    }
}
