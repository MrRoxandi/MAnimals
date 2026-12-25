package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.content.roleplayEnabled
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
import java.util.UUID

class MAnimalsPluginTest {
    @Test
    fun `mechanics requiring an absent controller are not exposed`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val files = plugin.dataFolder.resolve("modules")
            val dependencies = mapOf("genetics" to "reproduction", "behavior" to "pet", "simulation" to "riding")
            for ((name, dependent) in dependencies) {
                plugin.core.onDisable()
                files.resolve("$name.yaml").writeText("enabled: false")
                plugin.onLoad()
                assertTrue(
                    plugin.core.modules
                        .all()
                        .none { it.id == NamespacedId.of(dependent) },
                ) { dependent }
                files.resolve("$name.yaml").writeText("enabled: true")
            }
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `veterinary profession requires active roleplay and its own switch`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val files = plugin.dataFolder.resolve("modules")
            assertTrue(!plugin.core.moduleFiles.enabled("professions"))
            plugin.core.onDisable()
            files.resolve("rp-memory.yaml").writeText("enabled: true")
            files.resolve("rp-interactions.yaml").writeText("enabled: true")
            plugin.onLoad()
            assertTrue(plugin.core.moduleFiles.enabled("professions"))
            plugin.core.onDisable()
            files.resolve("professions.yaml").writeText("enabled: false")
            plugin.onLoad()
            assertTrue(!plugin.core.moduleFiles.enabled("professions"))
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `individual switches keep bundled content loadable`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val files =
                plugin.dataFolder
                    .resolve("modules")
                    .listFiles()!!
                    .sortedBy { it.name }
            for (file in files) {
                val original = file.readText()
                plugin.core.onDisable()
                file.writeText("enabled: false")
                plugin.onLoad()
                val report = plugin.core.validate()
                assertTrue(!report.failed) { "${file.name}: ${report.diagnostics}" }
                assertTrue(!plugin.core.moduleFiles.enabled(file.nameWithoutExtension))
                file.writeText(original)
            }
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `pet uses the published module settings on reload and keeps startup registration`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val pet = requireNotNull(plugin.core.pet())
            val cat = Individual(UUID.randomUUID(), NamespacedId.of("cat"), null, 1, emptyMap())
            val path = plugin.dataFolder.resolve("modules/pet.yaml")
            path.writeText("enabled: false\npet: {commands: {follow: 0}}")
            assertTrue(!plugin.core.reload().failed)
            assertEquals(setOf("follow"), pet.available(cat))
            assertTrue(plugin.core.pet() === pet)
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `server can start with every optional mechanic switched off`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val root = plugin.dataFolder
            plugin.core.onDisable()
            root.resolve("modules").listFiles()!!.forEach { it.writeText("enabled: false") }
            plugin.onLoad()
            plugin.core.onEnable()
            val core: MAnimalsCore = plugin.core
            assertEquals(listOf("rp-cleanup"), core.modules.all().map { it.id.path })
            assertTrue(core.species().all().isNotEmpty())
            assertTrue(core.species().all().all { it.needs.isEmpty() && it.removedGoals.isEmpty() })
            assertTrue(core.snapshot()!!.behaviors.isEmpty())
            assertTrue(core.taming() == null && core.pet() == null && core.storage() == null)
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    fun `plugin loads and enables`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            assertTrue(plugin.isEnabled)
            val files = plugin.dataFolder.resolve("modules")
            val names = listOf("pet", "behavior", "feeding", "card", "taming", "needs", "bridge-worldguard")
            for (name in names + listOf("scars", "professions", "workers", "bags")) {
                assertTrue(files.resolve("$name.yaml").readText().contains("enabled: true"))
            }
            assertTrue(files.resolve("rp-memory.yaml").readText().contains("enabled: false"))
            val core = plugin.core
            assertNotNull(core.pet())
            assertNotNull(core.taming())
            val ids = setOf("rp-memory", "rp-interactions", "rp-documents")
            assertTrue(ids.none { core.modules.get(NamespacedId.of(it)) != null })
            assertNotNull(core.modules.get(NamespacedId.of("rp-cleanup")))
            assertTrue(!roleplayEnabled("rp: { enabled: false }"))
            assertTrue(!roleplayEnabled("rp: { enabled: 'true' }"))
            assertTrue(roleplayEnabled("rp: { enabled: true }"))
            assertEquals(ids + "rp-cleanup", rpModules(plugin, core).map { it.id.path }.toSet())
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
