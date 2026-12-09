package dev.roxandi.manimals.plugin

import io.papermc.paper.plugin.bootstrap.PluginProviderContext
import io.papermc.paper.plugin.loader.PluginClasspathBuilder
import io.papermc.paper.plugin.loader.library.ClassPathLibrary
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

class MAnimalsPluginTest {
    @Test
    fun `plugin loads and enables`() {
        MockBukkit.mock()
        try {
            assertTrue(MockBukkit.load(MAnimalsPlugin::class.java).isEnabled)
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `the admin permissions and the wildcard children are declared`() {
        val server = MockBukkit.mock()
        try {
            MockBukkit.load(MAnimalsPlugin::class.java)
            val admin = server.pluginManager.getPermission("manimals.admin")
            val wildcard = server.pluginManager.getPermission("manimals.admin.*")
            assertNotNull(admin)
            assertNotNull(wildcard)
            assertEquals(true, wildcard?.children?.get("manimals.admin.spawn"))
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `loader adds one Maven resolver for the library list`() {
        val libraries = mutableListOf<ClassPathLibrary>()
        val builder =
            object : PluginClasspathBuilder {
                override fun addLibrary(classPathLibrary: ClassPathLibrary) = apply { libraries += classPathLibrary }

                override fun getContext(): PluginProviderContext = error("the loader does not need it")
            }

        MAnimalsLoader().classloader(builder)

        assertInstanceOf(MavenLibraryResolver::class.java, libraries.single())
    }

    @Test
    fun `a failed ma reload keeps the old snapshot`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val before = plugin.core.snapshot()?.revision
            val species = plugin.dataFolder.toPath().resolve("species")
            species.toFile().mkdirs()
            species.resolve("broken.yml").toFile().writeText("a: [b")
            plugin.core.reload()
            assertTrue(plugin.core.snapshot()?.revision == before)
        } finally {
            MockBukkit.unmock()
        }
    }
}
