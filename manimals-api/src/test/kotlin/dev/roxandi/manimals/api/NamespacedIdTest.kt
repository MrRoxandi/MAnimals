package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.LootProvider
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.api.providers.Vec3
import org.bukkit.entity.Mob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class NamespacedIdTest {
    @Test
    fun `an id is two parts with a colon`() {
        val id = checkNotNull(NamespacedId.parse("truffles:hunting"))
        assertEquals("truffles", id.namespace)
        assertEquals("hunting", id.path)
        assertEquals("truffles:hunting", id.toString())
        assertEquals("truffles:hunting", id.value)
    }

    @Test
    fun `a nested path keeps its slash`() {
        val id = checkNotNull(NamespacedId.parse("manimals:fantasy/griffin"))
        assertEquals("fantasy/griffin", id.path)
    }

    @Test
    fun `bad text is null and never throws`() {
        listOf("", "horse", ":horse", "horse:", "Horse:x", "a:b:c", "manimals:bad space", "манималс:лошадь").forEach {
            assertNull(NamespacedId.parse(it), it)
        }
    }

    @Test
    fun `a bare path gets the default namespace and a bad part is refused`() {
        assertEquals("manimals:ground", NamespacedId.of("ground").value)
        assertEquals("minecraft:dirt", NamespacedId.of("minecraft", "dirt").value)
        assertThrows<IllegalArgumentException> { NamespacedId.of("Minecraft", "dirt") }
        assertThrows<IllegalArgumentException> { NamespacedId.of("minecraft", "bad space") }
    }

    @Test
    fun `ids order by their text`() {
        assertTrue(NamespacedId.of("a") < NamespacedId.of("b"))
        assertEquals(0, NamespacedId.of("a").compareTo(NamespacedId.of("a")))
    }

    @Test
    fun `a registry entry has priority zero by default`() {
        val entry =
            object : RegistryEntry {
                override val id: NamespacedId = NamespacedId.of("test")
            }
        assertEquals(0, entry.priority)
    }

    @Test
    fun `a station type does nothing until it says what an animal does there`() {
        val type =
            object : StationType {
                override val id: NamespacedId = NamespacedId.of("nest")
            }
        assertEquals(StationUse.NONE, type.use)
        assertEquals(listOf("NONE", "FEED", "DRINK", "HOME"), StationUse.entries.map { it.name })
    }

    @Test
    fun `a module starts with no requirements and its hooks do nothing`() {
        val module =
            object : AnimalModule {
                override val id: NamespacedId = NamespacedId.of("test")
            }
        assertTrue(module.requires.isEmpty())
        assertTrue(module.replaces.isEmpty())
        val registries =
            object : Registries {
                override val moduleData: Registry<ModuleDataCodec<*>> get() = error("not used")
                override val behaviorStates: Registry<BehaviorStateType> get() = error("not used")
                override val needs: Registry<NeedType> get() = error("not used")
                override val personalityAxes: Registry<PersonalityAxis> get() = error("not used")
                override val emotions: Registry<EmotionType> get() = error("not used")
                override val itemProviders: ItemProviders get() = error("not used")
                override val placeholders: Registry<PlaceholderService> get() = error("not used")
                override val placeholderProviders: Registry<PlaceholderProvider> get() = error("not used")
                override val lootProviders get() = error("not used")
                override val seasonProviders get() = error("not used")
                override val protectionProviders get() = error("not used")
                override val guiTabs: Registry<GuiTab> get() = error("not used")
                override val stations: Registry<StationType> get() = error("not used")
                override val cropProviders: Registry<CropProvider> get() = error("not used")
                override val genetics: Registry<Genetics> get() = error("not used")
            }
        module.onLoad(registries)
        val snapshot =
            object : ContentSnapshot {
                override val revision: Long = 1
            }
        module.onEnable(snapshot)
        module.onReload(snapshot)
        module.onDisable()
        val animal =
            object : Animal {
                override val id = java.util.UUID.randomUUID()
                override val species = NamespacedId.of("test")
            }
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        module.onForget(animal)
        val state = object : BehaviorState {}
        val body =
            java.lang.reflect.Proxy.newProxyInstance(
                Mob::class.java.classLoader,
                arrayOf(Mob::class.java),
            ) { _, _, _ -> null } as Mob
        state.onEnter(animal, body)
        assertTrue(state.onTick(animal, body) == BehaviorStatus.RUNNING)
        state.onExit(animal, body)
        module.onSimulate(SimulationTurn(animal, Lod.SLEEPING, 20, catchUp = true))
        assertFalse(Lod.SLEEPING == Lod.FULL)
    }

    @Test
    fun `pre events are cancellable and post events are not`() {
        val animal =
            object : Animal {
                override val id = java.util.UUID.randomUUID()
                override val species = NamespacedId.of("test")
            }
        val pre =
            object : AnimalPreEvent(animal) {
                override fun getHandlers(): org.bukkit.event.HandlerList = org.bukkit.event.HandlerList()
            }
        assertFalse(pre.isCancelled)
        pre.isCancelled = true
        assertTrue(pre.isCancelled)
        assertEquals(animal, pre.animal)
        assertFalse(pre.isAsynchronous)

        val post =
            object : AnimalPostEvent(animal) {
                override fun getHandlers(): org.bukkit.event.HandlerList = org.bukkit.event.HandlerList()
            }
        assertEquals(animal, post.animal)
        assertFalse(org.bukkit.event.Cancellable::class.java.isInstance(post))
    }

    @Test
    fun `a transform starts at the origin and unit scale`() {
        val transform = ModelTransform()
        assertEquals(Vec3.ZERO, transform.offset)
        assertEquals(Vec3.ZERO, transform.rotation)
        assertEquals(1.0, transform.scale)
        assertEquals(0.0, Vec3.ZERO.x)
        assertEquals(AnimationMode.ONCE, AnimationMode.valueOf("ONCE"))
    }
}
