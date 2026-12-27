package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.Material
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockbukkit.mockbukkit.MockBukkit
import java.io.File
import java.util.jar.JarFile

class StandaloneAddonTest {
    private val server = MockBukkit.mock(PetServer())
    private val manager = server.pluginManager
    private val host = manager.loadPlugin(MAnimalsPlugin::class.java) as MAnimalsPlugin
    private val jar = File(checkNotNull(System.getProperty("addon.jar")))
    private val id = NamespacedId.of("truffles", "hunting")
    private val species = NamespacedId.of("hunter")
    private val profile =
        """
        capabilities:
          behavior: true
          simulation: true
          taming: true
          ownership: true
          cosmetics: true
          riding: true
          truffles:hunting: true
        """.trimIndent()

    private fun config(
        path: String,
        text: String,
    ) {
        val file = host.dataFolder.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(text)
    }

    private fun hunter(params: String = "") =
        """
        body: {type: CAT, movement: ground}
        behavior:
          regions:
            activity:
              initial: hunt
              states:
                hunt:
                  class: truffles:hunting
                  params: {$params}
                  transitions:
                    - on: goal_done -> found
                    - on: goal_failed -> missed
                found: {after: 1m -> hunt}
                missed: {after: 1m -> hunt}
        """.trimIndent()

    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `the standalone plugin registers from its own jar before content compilation`() {
        JarFile(jar).use { file ->
            assertNotNull(file.getEntry("paper-plugin.yml"))
            assertFalse(file.entries().asSequence().any { it.name.startsWith("dev/roxandi/manimals/") })
        }
        val addon = MockBukkit.loadJar(jar)
        assertEquals(jar.toURI().toURL(), addon.javaClass.protectionDomain.codeSource.location)
        assertFalse(addon.isEnabled)
        assertNull(host.core.modules.get(id))
        config("profiles/hunter.yml", profile)
        config("profiles/quiet.yml", "capabilities: {behavior: true, simulation: true}")
        config("species/hunter.yml", hunter())
        manager.enablePlugin(host)
        val core = host.core
        val module = checkNotNull(core.modules.get(id))
        val source = checkNotNull(module.origin)
        assertEquals("Truffles", source.plugin)
        assertEquals(addon.pluginMeta.version, source.version)
        assertEquals("truffles:hunting", source.id)
        assertEquals(setOf("manimals:riding"), source.dependencies)
        assertTrue(core.profiles().resolve("hunter", species)!!.allows(id.value))
        assertFalse(core.profiles().resolve("quiet", species)!!.allows(id.value))
        assertFalse(registered(addon))
        manager.enablePlugin(addon)
        assertTrue(registered(addon))
        assertEquals(core, server.servicesManager.load(MAnimals::class.java))
        val states = core.registries.behaviorStates
        assertThrows<IllegalStateException> { states.register(checkNotNull(states.get(id))) }
        val world = FarmWorld(server).also(server::addWorld)
        val at = world.spawnLocation
        at.block.getRelative(0, -1, 0).type = Material.PODZOL
        server.addPlayer().teleport(at)
        val hunt = checkNotNull(core.spawner().spawnProfile(species, at, "hunter"))
        val quiet = checkNotNull(core.spawner().spawnProfile(species, at, "quiet"))
        tickUntil { core.control().inState(hunt, "activity/found") }
        assertTrue(core.control().inState(quiet, "activity/hunt"))
        assertTrue(core.profiles().change(hunt, "quiet"))
        manager.disablePlugin(addon)
        assertFalse(registered(addon))
        val report = commands(core, server).handle(server.consoleSender, "doctor")
        assertTrue(report.any { it.startsWith("registered modules:") && id.value in it }, report.toString())
        val stopped = checkNotNull(core.spawner().spawnProfile(species, at, "hunter"))
        tickUntil { core.control().inState(stopped, "activity/missed") }
    }

    private fun tickUntil(done: () -> Boolean) {
        // waitAsyncTasksFinished cancels the repeating server tick before the second decision.
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        repeat(500) {
            scheduler.performOneTick()
            if (done()) return
        }
        error("The expected behavior transition never ran")
    }

    private fun registered(addon: org.bukkit.plugin.Plugin) =
        AnimalProfileChanged.getHandlerList().registeredListeners.any { it.plugin === addon }

    @Test
    fun `loading the jar after host enable cannot change compiled content`() {
        manager.enablePlugin(host)
        val addon = MockBukkit.loadJar(jar)
        manager.enablePlugin(addon)
        assertFalse(host.core.reload().failed)
        assertNull(host.core.modules.get(id))
        assertFalse(registered(addon))
    }

    @Test
    fun `missing optional riding skips truffles and rejects profiles relying on it`() {
        config("modules/riding.yaml", "enabled: false")
        host.onLoad()
        val addon = MockBukkit.loadJar(jar)
        manager.enablePlugin(host)
        manager.enablePlugin(addon)
        assertNull(host.core.riding())
        assertNull(host.core.modules.get(id))
        assertNull(
            host.core.registries.behaviorStates
                .get(id),
        )
        assertFalse(registered(addon))
        config("profiles/hunter.yml", profile)
        assertTrue(host.core.validate().failed)
    }

    @Test
    fun `a bad state parameter or missing profile dependency leaves the previous snapshot live`() {
        val addon = MockBukkit.loadJar(jar)
        manager.enablePlugin(host)
        manager.enablePlugin(addon)
        config("species/hunter.yml", hunter("trait: sniffer"))
        assertFalse(host.core.reload().failed)
        val revision = host.core.revision
        config("species/hunter.yml", hunter("trait: unknown"))
        assertTrue(host.core.reload().failed)
        config("species/hunter.yml", hunter())
        config("profiles/hunter.yml", "capabilities: {'truffles:hunting': true}")
        val report = host.core.reload()
        assertTrue(report.failed)
        assertTrue(report.diagnostics.any { "truffles:hunting requires riding" in it.message })
        assertEquals(revision, host.core.revision)
    }
}
