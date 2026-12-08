package dev.roxandi.manimals.plugin

import io.papermc.paper.plugin.bootstrap.PluginProviderContext
import io.papermc.paper.plugin.loader.PluginClasspathBuilder
import io.papermc.paper.plugin.loader.library.ClassPathLibrary
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver
import org.junit.jupiter.api.Assertions.assertInstanceOf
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
}
