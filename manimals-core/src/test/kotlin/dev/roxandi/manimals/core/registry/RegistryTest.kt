package dev.roxandi.manimals.core.registry

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.RegistryEntry
import dev.roxandi.manimals.api.RegistryKinds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

private data class Entry(
    override val id: NamespacedId,
    override val priority: Int = 0,
    val label: String = id.path,
) : RegistryEntry

class RegistryTest {
    private val messages = mutableListOf<String>()
    private val registry = SimpleRegistry<Entry>("need") { messages += it }
    private val id = NamespacedId.of("hunger")

    @Test
    fun `a second entry of an id needs an override`() {
        registry.register(Entry(id))
        assertThrows<IllegalStateException> { registry.register(Entry(id, label = "second")) }
        registry.register(Entry(id, label = "second"), override = true)
        assertEquals("second", registry.get(id)?.label)
    }

    @Test
    fun `a greater priority wins and a smaller one is ignored with a log line`() {
        registry.register(Entry(id, priority = 1, label = "one"))
        registry.register(Entry(id, priority = 5, label = "five"), override = true)
        assertEquals("five", registry.get(id)?.label)
        registry.register(Entry(id, priority = 3, label = "three"), override = true)
        assertEquals("five", registry.get(id)?.label)
        assertTrue(messages.any { "priority 5 replaces priority 1" in it })
        assertTrue(messages.any { "priority 3 ignored" in it })
    }

    @Test
    fun `an equal priority goes to the later entry`() {
        registry.register(Entry(id, priority = 2, label = "first"))
        registry.register(Entry(id, priority = 2, label = "later"), override = true)
        assertEquals("later", registry.get(id)?.label)
    }

    @Test
    fun `decorators run from the lowest priority to the highest`() {
        registry.register(Entry(id))
        registry.decorate(id, priority = 10) { entry -> entry.copy(label = "${entry.label}+10") }
        registry.decorate(id, priority = 1) { entry -> entry.copy(label = "${entry.label}+1") }
        assertEquals("hunger+1+10", registry.get(id)?.label)
    }

    @Test
    fun `a decorator needs a registered id`() {
        assertThrows<IllegalArgumentException> { registry.decorate(NamespacedId.of("lost")) { it } }
    }

    @Test
    fun `all applies decorators and keeps the registration order`() {
        val thirst = NamespacedId.of("thirst")
        registry.register(Entry(id))
        registry.register(Entry(thirst))
        registry.decorate(id) { entry -> entry.copy(label = "x") }
        assertEquals(listOf("x", "thirst"), registry.all().map { it.label })
        assertNull(registry.get(NamespacedId.of("lost")))
    }

    @Test
    fun `a frozen registry refuses changes and still reads`() {
        registry.register(Entry(id))
        registry.freeze()
        assertTrue(registry.isFrozen)
        assertThrows<IllegalStateException> { registry.register(Entry(NamespacedId.of("thirst"))) }
        assertThrows<IllegalStateException> { registry.decorate(id) { it } }
        assertEquals("hunger", registry.get(id)?.label)
    }

    @Test
    fun `the core registries know every kind and refuse a typo`() {
        val registries = CoreRegistries()
        val need = registries.registry<Entry>(RegistryKinds.NEED)
        need.register(Entry(id))
        assertEquals("hunger", need.get(id)?.label)
        assertThrows<IllegalArgumentException> { registries.registry<Entry>("needs") }

        registries.freeze()
        assertThrows<IllegalStateException> { need.register(Entry(NamespacedId.of("thirst"))) }
    }
}
