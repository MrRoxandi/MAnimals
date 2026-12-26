package dev.roxandi.manimals.adapter.bettermodel

import dev.roxandi.manimals.testkit.Bbmodel
import dev.roxandi.manimals.testkit.Bone
import dev.roxandi.manimals.testkit.testModels
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kr.toxicity.model.api.BetterModel
import kr.toxicity.model.api.BetterModelPlatform
import kr.toxicity.model.api.animation.AnimationIterator
import kr.toxicity.model.api.bone.BoneName
import kr.toxicity.model.api.bone.RenderedBone
import kr.toxicity.model.api.data.blueprint.BlueprintAnimation
import kr.toxicity.model.api.data.blueprint.BlueprintElement
import kr.toxicity.model.api.data.renderer.ModelRenderer
import kr.toxicity.model.api.data.renderer.RendererGroup
import kr.toxicity.model.api.platform.PlatformEntity
import kr.toxicity.model.api.platform.PlatformItemStack
import kr.toxicity.model.api.tracker.EntityTracker
import kr.toxicity.model.api.tracker.EntityTrackerRegistry
import kr.toxicity.model.api.tracker.TrackerUpdateAction
import kr.toxicity.model.api.util.TransformedItemStack
import kr.toxicity.model.api.util.function.BonePredicate
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.joml.Vector3f
import org.mockbukkit.mockbukkit.persistence.PersistentDataContainerMock
import java.util.Optional
import java.util.UUID
import java.util.function.Predicate

/**
 * The API of BetterModel over the synthetic models: one entity, its trackers by model name, and bones that remember
 * what was done to them. Like BetterModel it draws nothing on a bone without cubes ([empty]).
 */
internal class BetterModelWorld(
    private val empty: Set<String> = emptySet(),
) {
    val air = item(true)
    val trackers = HashMap<String, EntityTracker>()

    /** The bones of every model ever drawn, by model and bone name. */
    val bones = HashMap<String, Map<String, RenderedBone>>()

    // The classes of BetterModel ask for the platform when they are first loaded, so it is mocked before any of them.
    init {
        mockkStatic(BetterModel::class)
        val platform = mockk<BetterModelPlatform>()
        every { platform.adapter().air() } returns air
        every { BetterModel.platform() } returns platform
    }

    private val renderers = testModels.associateTo(mutableMapOf()) { it.name to renderer(it) }

    fun install(model: Bbmodel) {
        renderers[model.name] = renderer(model)
    }

    val entity: Entity =
        mockk {
            val data = PersistentDataContainerMock()
            every { uniqueId } returns UUID.randomUUID()
            every { persistentDataContainer } returns data
            every { location } returns Location(null, 10.0, 64.0, -3.0)
        }

    init {
        every { BetterModel.modelOrNull(any()) } answers { renderers[firstArg()] }
        val registry = mockk<EntityTrackerRegistry>()
        every { registry.tracker(any<String>()) } answers { trackers[firstArg()] }
        every { BetterModel.registry(any<PlatformEntity>()) } returns Optional.of(registry)
    }

    fun backend(warn: (String) -> Unit = {}) =
        BetterModelBackend(warn) { BonePlace(Vector3f(1f, 2f, 3f), Vector3f(0f, 90f, 0f)) }

    fun close() = unmockkAll()

    fun bone(
        model: String,
        name: String,
    ): RenderedBone = checkNotNull(bones[model]?.get(name))

    private fun item(isAir: Boolean): PlatformItemStack =
        mockk {
            every { this@mockk.isAir } returns isAir
            every { clone() } returns this
        }

    private fun group(
        model: String,
        node: Bone,
    ): RendererGroup {
        val bone = node.name
        val nested = node.children.map { group(model, it) }.associateByTo(linkedMapOf()) { it.name() }
        val stack =
            if (bone in empty) {
                air
            } else {
                item(false)
            }
        val name = mockk<BoneName> { every { rawName() } returns bone }
        val source = mockk<BlueprintElement.Group> { every { visibility() } returns (bone != "invisible") }
        return mockk(name = "$model/$bone") {
            every { itemStack } answers { TransformedItemStack.of(Vector3f(), Vector3f(), Vector3f(1f), stack) }
            every { this@mockk.name() } returns name
            every { children } returns nested
            every { parent } returns source
        }
    }

    private fun renderer(model: Bbmodel): ModelRenderer {
        val roots = model.bones.map { group(model.name, it) }.associateByTo(linkedMapOf()) { it.name() }

        fun flatten(group: RendererGroup): List<RendererGroup> =
            listOf(group) + group.children.values.flatMap(::flatten)

        val groups = roots.values.flatMap(::flatten)
        return mockk {
            every { rendererGroups() } returns roots
            every { flatten() } answers { groups.stream() }
            every { animations() } returns
                model.animations.associateWith {
                    BlueprintAnimation(it, AnimationIterator.Type.LOOP, 1f, false, emptyMap(), mockk(), mockk())
                }
            every { getOrCreate(any<PlatformEntity>()) } answers {
                trackers.getOrPut(model.name) { tracker(model.name, groups) }
            }
        }
    }

    private fun tracker(
        model: String,
        groups: List<RendererGroup>,
    ): EntityTracker {
        val rendered =
            groups.associate { group ->
                val bone = mockk<RenderedBone>()
                every { bone.group } returns group
                every { bone.name() } returns group.name()
                every { bone.tint(any<Predicate<RenderedBone>>(), any()) } answers {
                    firstArg<Predicate<RenderedBone>>().test(bone)
                }
                every { bone.itemStack(any(), any()) } answers {
                    firstArg<Predicate<RenderedBone>>().test(bone) && group.name().rawName() !in empty
                }
                group.name().rawName() to bone
            }
        bones[model] = rendered
        val renderer = renderers.getValue(model)

        fun apply(
            action: TrackerUpdateAction,
            predicate: BonePredicate,
        ): Boolean = rendered.values.map { action.test(it, predicate) }.any { it }

        val tracker = mockk<EntityTracker>(name = model, relaxed = true)
        every { tracker.renderer() } returns renderer
        every { tracker.name() } returns model
        every { tracker.close() } answers { trackers.remove(model) }
        every { tracker.bone(any<Predicate<RenderedBone>>()) } answers {
            rendered.values.firstOrNull { firstArg<Predicate<RenderedBone>>().test(it) }
        }
        every { tracker.update(any<TrackerUpdateAction>(), any<BonePredicate>()) } answers {
            apply(firstArg(), secondArg())
        }
        every { tracker.tryUpdate(any(), any()) } answers { apply(firstArg(), secondArg()) }
        return tracker
    }
}
