package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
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
    fun `every kind of registry has a name`() {
        assertEquals(RegistryKinds.ALL.size, RegistryKinds.ALL.toSet().size)
        assertTrue(RegistryKinds.NEED in RegistryKinds.ALL)
        assertTrue(RegistryKinds.STORAGE in RegistryKinds.ALL)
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
    fun `a module starts with no requirements and its hooks do nothing`() {
        val module =
            object : AnimalModule {
                override val id: NamespacedId = NamespacedId.of("test")
            }
        assertTrue(module.requires.isEmpty())
        assertTrue(module.replaces.isEmpty())
        val registries =
            object : Registries {
                override fun <T : RegistryEntry> registry(kind: String): Registry<T> = error("not used")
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
        module.onTick(animal, Lod.FULL)
        module.onCatchUp(animal, 20)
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
