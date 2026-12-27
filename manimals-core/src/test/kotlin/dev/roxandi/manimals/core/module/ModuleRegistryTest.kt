package dev.roxandi.manimals.core.module

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

private class FakeModule(
    id: String,
    override val requires: Set<NamespacedId> = emptySet(),
    override val replaces: Set<NamespacedId> = emptySet(),
    private val onLoadAction: () -> Unit = {},
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of(id)

    override fun onLoad(registries: Registries) = onLoadAction()
}

class ModuleRegistryTest {
    private val messages = mutableListOf<String>()
    private val registry = ModuleRegistry { messages += it }

    private fun module(
        id: String,
        requires: Set<String> = emptySet(),
        replaces: Set<String> = emptySet(),
    ) = FakeModule(id, requires.map { NamespacedId.of(it) }.toSet(), replaces.map { NamespacedId.of(it) }.toSet())

    @Test
    fun `a module loads after the ones it requires, whatever the registration order`() {
        registry.register(module("c", requires = setOf("b")))
        registry.register(module("a"))
        registry.register(module("b", requires = setOf("a")))
        assertEquals(listOf("a", "b", "c"), registry.resolve().map { it.id.path })
    }

    @Test
    fun `a requires cycle is a clear error`() {
        registry.register(module("a", requires = setOf("b")))
        registry.register(module("b", requires = setOf("a")))
        val error = assertThrows<ModuleException> { registry.resolve() }
        assertEquals("requires cycle: manimals:a -> manimals:b -> manimals:a", error.message)
    }

    @Test
    fun `a missing requirement is an error with both ids`() {
        registry.register(module("a", requires = setOf("lost")))
        val error = assertThrows<ModuleException> { registry.resolve() }
        assertEquals("module manimals:a requires manimals:lost, which is not loaded", error.message)
    }

    @Test
    fun `a replacement takes the place of the module and its requirements`() {
        registry.register(module("old"))
        registry.register(module("new", replaces = setOf("old")))
        registry.register(module("user", requires = setOf("old")))
        assertEquals(listOf("new", "user"), registry.resolve().map { it.id.path })
    }

    @Test
    fun `a disabled replacer leaves the replaced module in place`() {
        registry.register(module("old"))
        registry.register(module("new", replaces = setOf("old")))
        assertEquals(listOf("old"), registry.resolve(setOf(NamespacedId.of("new"))).map { it.id.path })
    }

    @Test
    fun `a cycle of replacements is an error`() {
        registry.register(module("a", replaces = setOf("b")))
        registry.register(module("b", replaces = setOf("a")))
        registry.register(module("c", requires = setOf("a")))
        val error = assertThrows<ModuleException> { registry.resolve() }
        assertTrue("replaces cycle" in error.message.orEmpty(), error.message)
    }

    @Test
    fun `two modules replacing one id are logged`() {
        registry.register(module("a"))
        registry.register(module("x", replaces = setOf("a")))
        registry.register(module("y", replaces = setOf("a")))
        registry.resolve()
        assertTrue(messages.any { "manimals:a is replaced by manimals:y and manimals:x" in it }, messages.toString())
    }

    @Test
    fun `a duplicate or a late registration throws`() {
        registry.register(module("a"))
        assertThrows<IllegalArgumentException> { registry.register(module("a")) }
        registry.freeze()
        assertThrows<IllegalStateException> { registry.register(module("b")) }
    }

    @Test
    fun `the loaded order is what the service shows`() {
        val a = module("a")
        val b = module("b")
        registry.register(a)
        registry.register(b)
        val ordered = registry.resolve()
        registry.loaded(ordered)
        registry.freeze()
        assertEquals(listOf(a, b), registry.all())
        assertEquals(a, registry.get(NamespacedId.of("a")))
        assertNull(registry.get(NamespacedId.of("lost")))
        assertThrows<IllegalStateException> { registry.loaded(emptyList()) }
        assertThrows<UnsupportedOperationException> { (registry.all() as MutableList).clear() }
    }

    @Test
    fun `the onLoad hooks run in the resolved order`() {
        val calls = mutableListOf<String>()
        registry.register(FakeModule("a", onLoadAction = { calls += "a" }))
        registry.register(FakeModule("b", requires = setOf(NamespacedId.of("a")), onLoadAction = { calls += "b" }))
        registry.register(FakeModule("c", onLoadAction = { calls += "c" }))
        val ordered = registry.resolve()
        val registries =
            object : Registries {
                override val moduleData get() = error("not used")
                override val behaviorStates get() = error("not used")
                override val needs get() = error("not used")
                override val personalityAxes get() = error("not used")
                override val emotions get() = error("not used")
                override val itemProviders get() = error("not used")
                override val placeholders get() = error("not used")
                override val placeholderProviders get() = error("not used")
                override val lootProviders get() = error("not used")
                override val seasonProviders get() = error("not used")
                override val protectionProviders get() = error("not used")
                override val guiTabs get() = error("not used")
                override val stations get() = error("not used")
                override val cropProviders get() = error("not used")
                override val genetics get() = error("not used")
            }
        ordered.forEach { it.onLoad(registries) }
        assertEquals(listOf("a", "b", "c"), calls)
    }
}

class ModuleReplacesCycleTest {
    private fun module(
        name: String,
        replaced: String,
    ): AnimalModule = FakeModule(name, replaces = setOf(NamespacedId.of(replaced)))

    @Test
    fun `modules that replace each other are an error, not two missing modules`() {
        val registry = ModuleRegistry {}
        registry.register(module("a", "b"))
        registry.register(module("b", "a"))
        assertThrows<ModuleException> { registry.resolve() }
    }

    @Test
    fun `a module that replaces itself is an error`() {
        val registry = ModuleRegistry {}
        registry.register(module("a", "a"))
        assertThrows<ModuleException> { registry.resolve() }
    }
}
