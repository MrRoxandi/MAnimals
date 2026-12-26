package dev.roxandi.manimals.adapter.bettermodel

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelClip
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.testkit.Bbmodel
import dev.roxandi.manimals.testkit.Bone
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import kr.toxicity.model.api.BetterModelPlatform
import kr.toxicity.model.api.animation.AnimationIterator
import kr.toxicity.model.api.animation.AnimationModifier
import kr.toxicity.model.api.bukkit.BetterModelBukkit
import kr.toxicity.model.api.data.blueprint.BlueprintAnimation
import kr.toxicity.model.api.event.ModelSpawnAtPlayerEvent
import kr.toxicity.model.api.event.PluginEndReloadEvent
import kr.toxicity.model.api.event.PluginStartReloadEvent
import kr.toxicity.model.api.nms.PlayerChannelHandler
import kr.toxicity.model.api.platform.PlatformPlayer
import kr.toxicity.model.api.util.TransformedItemStack
import org.bukkit.Color
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.function.Consumer

private const val MODEL = "test_quadruped"
private val QUADRUPED = NamespacedId.of(MODEL)
private val BOW = NamespacedId.of("test_cosmetic_bow")
private const val HEAD = "cos#head@large"

class BetterModelBackendTest {
    private val world = BetterModelWorld(empty = setOf("hit#head"))
    private val warnings = mutableListOf<String>()
    private val backend = world.backend { warnings += it }

    private fun spawn(): ModelTracker = checkNotNull(backend.spawnTracker(world.entity, QUADRUPED))

    private val tracker get() = world.trackers.getValue(MODEL)

    @AfterEach
    fun tearDown() = world.close()

    @Test
    fun `only installed models with rendered items are ready`() {
        assertTrue(backend.hasModel(QUADRUPED))
        assertTrue(!backend.hasModel(NamespacedId.of("absent")))
    }

    @Test
    fun `initially hidden parts scars and their descendants cannot supply the entire body`() {
        val id = NamespacedId.of("hidden")
        val hidden = listOf(Bone("part#saddle/war", listOf(Bone("stirrup"))), Bone("scar#head"))
        world.install(Bbmodel(id.path, listOf(Bone("hit#head", hidden))))
        assertFalse(backend.hasModel(id))
        world.install(Bbmodel(id.path, listOf(Bone("invisible"))))
        assertFalse(backend.hasModel(id))
        world.install(Bbmodel(id.path, listOf(Bone("hit#head", hidden + Bone("body")))))
        assertTrue(backend.hasModel(id))
    }

    @Test
    fun `nested model ids use the file name for trackers metadata and attachments`() {
        val body = requireNotNull(NamespacedId.parse("farm:animals/$MODEL"))
        val bow = requireNotNull(NamespacedId.parse("farm:cosmetics/${BOW.path}"))
        val handle = checkNotNull(backend.spawnTracker(world.entity, body))
        assertTrue(HEAD in backend.listBones(body))
        assertTrue("walk" in backend.listAnimations(body))
        backend.attach(handle, HEAD, bow, ModelTransform())
        verify { tracker.forceUpdate(true) }
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `a texture set reuses the tracker and resets to the original items`() {
        val handle = spawn()
        val seat = world.bone(MODEL, "seat#rider")
        backend.setTextures(handle, QUADRUPED)
        backend.setTextures(handle, null)
        verify(exactly = 2) { seat.itemStack(any(), any()) }
        verify(exactly = 0) { tracker.close() }
    }

    @Test
    fun `the same model is drawn once and another one closes it`() {
        spawn()
        val first = tracker
        spawn()
        verify(exactly = 0) { first.close() }

        backend.spawnTracker(world.entity, NamespacedId.of("test_bird"))
        verify { first.close() }
        assertEquals(setOf("test_bird"), world.trackers.keys)
    }

    @Test
    fun `a masked channel stops independently of locomotion`() {
        val handle = spawn()
        val modifier = slot<AnimationModifier>()
        backend.channel(handle, "", ModelClip("walk"))
        backend.channel(handle, "look", ModelClip("idle", blend = 4, priority = 2, bones = setOf(HEAD)))
        verify { tracker.animate(match<BlueprintAnimation> { it.name() == "manimals:look:idle" }, capture(modifier)) }
        assertEquals(2, modifier.captured.priority())
        backend.channel(handle, "look", null)
        verify { tracker.stopAnimation("manimals:look:idle") }
        verify(exactly = 0) { tracker.stopAnimation("manimals::walk") }
    }

    @Test
    fun `an animation replaces the one before it`() {
        val handle = spawn()
        val modifier = slot<AnimationModifier>()
        backend.playAnimation(handle, "walk", AnimationMode.LOOP)
        backend.playAnimation(handle, "swim", AnimationMode.LOOP)
        backend.playAnimation(handle, "lie_down", AnimationMode.ONCE)
        backend.stopAnimation(handle)
        backend.stopAnimation(handle)

        verifyOrder {
            tracker.animate("walk", any<AnimationModifier>())
            tracker.stopAnimation("walk")
            tracker.animate("lie_down", capture(modifier))
            tracker.stopAnimation("lie_down")
        }
        assertEquals(AnimationIterator.Type.PLAY_ONCE, modifier.captured.type())
        verify(exactly = 1) { tracker.stopAnimation("lie_down") }
        verify(exactly = 0) { tracker.animate("swim", any<AnimationModifier>()) }
    }

    @Test
    fun `tint is set on the named bone, ignoring case, and removed with white`() {
        val handle = spawn()
        backend.setTint(handle, "Seat#Rider", Color.RED)
        backend.setTint(handle, "seat#rider", null)

        val seat = world.bone(MODEL, "seat#rider")
        verify { seat.tint(any(), 0xFF0000) }
        verify { seat.tint(any(), 0xFFFFFF) }
    }

    @Test
    fun `a hidden part has no item and a shown one has its own`() {
        val handle = spawn()
        val part = world.bone(MODEL, "part#saddle/war")
        val items = mutableListOf<TransformedItemStack>()

        backend.setPartVisible(handle, "part#saddle/war", false)
        backend.setPartVisible(handle, "part#saddle/war", true)

        verify { part.itemStack(any(), capture(items)) }
        assertEquals(listOf(true, false), items.map { it.isAir })
    }

    @Test
    fun `an attached model is moved and scaled and detach restores the bone`() {
        val handle = spawn()
        val head = world.bone(MODEL, HEAD)
        val items = mutableListOf<TransformedItemStack>()

        backend.attach(handle, HEAD, BOW, ModelTransform(offset = Vec3(0.0, 1.0, 0.0), scale = 2.0))
        backend.detach(handle, HEAD)

        verify { head.itemStack(any(), capture(items)) }
        assertEquals(1f, items[0].offset().y)
        assertEquals(2f, items[0].scale().x)
        assertEquals(head.group.itemStack.itemStack(), items[1].itemStack())
        verify { tracker.forceUpdate(true) }
        assertEquals(emptyList<String>(), warnings)
    }

    @Test
    fun `a bone without cubes and a missing model are warned about`() {
        val handle = spawn()
        backend.attach(handle, "hit#head", BOW, ModelTransform())
        backend.attach(handle, HEAD, NamespacedId.of("nothing"), ModelTransform())

        assertTrue("hit#head" in warnings[0])
        assertTrue("nothing" in warnings[1])
    }

    @Test
    fun `a bone is placed from the entity`() {
        val place = checkNotNull(backend.boneWorldTransform(spawn(), "seat#rider"))

        assertEquals(Vec3(11.0, 66.0, 0.0), place.offset)
        assertEquals(Vec3(0.0, 90.0, 0.0), place.rotation)
    }

    @Test
    fun `viewer filter targets only this plugins model and follows current client responses`() {
        mockkStatic(BetterModelBukkit::class)
        val platform = mockk<BetterModelBukkit>()
        val listener = slot<Consumer<ModelSpawnAtPlayerEvent>>()
        val plugin = mockk<Plugin>()
        every { BetterModelBukkit.platform() } returns platform
        every {
            platform.eventBus().subscribe(plugin, ModelSpawnAtPlayerEvent::class.java, capture(listener))
        } returns mockk()
        val ready = mutableSetOf<UUID>()
        backend.filterViewers(plugin, ready::contains)
        spawn()
        val managed = tracker
        val viewer = mockk<PlatformPlayer>()
        val id = UUID(1, 2)
        val body = world.entity.uniqueId
        every { viewer.uuid() } returns id
        every { managed.sourceEntity().uuid() } returns body

        fun denied() = ModelSpawnAtPlayerEvent(viewer, managed).also(listener.captured::accept).isCancelled

        assertTrue(denied())
        ready += id
        assertFalse(denied())
        ready.clear()
        assertTrue(denied())
        backend.removeTracker(world.entity)
        assertFalse(denied())
    }

    @Test
    fun `a cancelled viewer who confirms before the next batch can receive the existing model`() {
        val handle = spawn()
        val registry = tracker.registry()
        val waiting = mockk<PlayerChannelHandler>(relaxed = true)
        val watching = mockk<PlayerChannelHandler>(relaxed = true)
        val declined = mockk<PlayerChannelHandler>(relaxed = true)
        every { waiting.uuid() } returns UUID(1, 2)
        every { watching.uuid() } returns UUID(1, 3)
        every { declined.uuid() } returns UUID(1, 4)
        every { registry.viewedPlayer() } answers { listOf(waiting, watching, declined).stream() }
        every { tracker.isSpawned(watching.uuid()) } returns true
        backend.refreshViewers(handle) { it != declined.uuid() }
        verify(exactly = 1) { registry.spawnIfNotSpawned(waiting.player()) }
        verify(exactly = 0) { registry.spawnIfNotSpawned(watching.player()) }
        verify(exactly = 0) { registry.spawnIfNotSpawned(declined.player()) }
        verify(exactly = 0) { tracker.close() }
    }

    @Test
    fun `reload invalidates access until a successful end event`() {
        mockkStatic(BetterModelBukkit::class)
        val platform = mockk<BetterModelBukkit>()
        val listener = slot<Consumer<PluginEndReloadEvent>>()
        val start = slot<Consumer<PluginStartReloadEvent>>()
        val plugin = mockk<Plugin>()
        every { BetterModelBukkit.platform() } returns platform
        every {
            platform.eventBus().subscribe(plugin, PluginEndReloadEvent::class.java, capture(listener))
        } returns mockk()
        every {
            platform.eventBus().subscribe(plugin, PluginStartReloadEvent::class.java, capture(start))
        } returns mockk()
        val states = mutableListOf<Boolean>()

        onBetterModelReload(plugin) { states += it }
        start.captured.accept(mockk())
        listener.captured.accept(PluginEndReloadEvent(BetterModelPlatform.ReloadResult.Failure(Exception())))
        start.captured.accept(mockk())
        listener.captured.accept(PluginEndReloadEvent(BetterModelPlatform.ReloadResult.Success(false, 1, mockk())))

        assertEquals(listOf(false, false, false, true), states)
    }
}
