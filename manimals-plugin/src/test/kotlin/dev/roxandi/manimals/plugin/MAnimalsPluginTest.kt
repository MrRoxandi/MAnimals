package dev.roxandi.manimals.plugin

import com.destroystokyo.paper.entity.ai.MobGoals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.content.roleplayEnabled
import io.papermc.paper.plugin.bootstrap.PluginProviderContext
import io.papermc.paper.plugin.loader.PluginClasspathBuilder
import io.papermc.paper.plugin.loader.library.ClassPathLibrary
import io.papermc.paper.plugin.loader.library.impl.MavenLibraryResolver
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.TimeUnit

// MockBukkit does not implement Paper's mob goal registry.
internal class PetServer : ServerMock() {
    override fun isOwnedByCurrentRegion(entity: org.bukkit.entity.Entity) = true

    private val goals =
        Proxy.newProxyInstance(MobGoals::class.java.classLoader, arrayOf(MobGoals::class.java)) { _, method, _ ->
            when (method.name) {
                "getAllGoals" -> emptyList<Any>()
                "addGoal", "removeGoal" -> null
                else -> error("Unexpected mob goal method: $method")
            }
        } as MobGoals

    override fun getMobGoals(): MobGoals = goals
}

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
        val server = MockBukkit.mock(PetServer())
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val pet = requireNotNull(plugin.core.pet())
            val owner = UUID(2, 2)
            val owned = requireNotNull(plugin.core.ownership()).getOwned(owner).toCompletableFuture()
            assertInstanceOf(OwnerRead.Ready::class.java, owned.get(5, TimeUnit.SECONDS))
            val world = server.addSimpleWorld("farm")
            val body = world.spawnEntity(world.spawnLocation, EntityType.CAT)
            val binder = plugin.core.animals() as AnimalBinder
            val cat = Individual(UUID(1, 1), NamespacedId.of("cat"), null, 1, emptyMap())
            IndividualCodec().write(body.persistentDataContainer, cat)
            binder.bind(body)
            val taming = requireNotNull(plugin.core.taming())
            assertTrue(taming.tame(cat, owner, "feeding", 10.0))
            assertEquals(owner, taming.owner(cat))
            assertEquals(10.0, taming.trust(cat))
            assertTrue(plugin.core.control().handlesPetCommand(cat, "follow"))
            assertTrue(pet.available(cat).isEmpty())
            val path = plugin.dataFolder.resolve("modules/pet.yaml")
            path.writeText("enabled: false\npet: {commands: {follow: 0}}")
            assertTrue(!plugin.core.reload().failed)
            assertTrue(plugin.core.pet() === pet)
            assertEquals(10.0, taming.trust(cat))
            assertEquals(setOf("follow"), pet.available(cat))
            assertEquals(setOf("follow"), pet.available(cat, owner))
            binder.release(body)
            assertTrue(pet.available(cat).isEmpty())
            assertTrue(!pet.command(cat, owner, "follow"))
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
            assertEquals(listOf("companion-data", "rp-cleanup"), core.modules.all().map { it.id.path })
            assertNotNull(core.registries.moduleData.get(NamespacedId.of("taming")))
            assertNotNull(core.registries.moduleData.get(NamespacedId.of("ownership")))
            assertTrue(core.ownership() == null)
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
