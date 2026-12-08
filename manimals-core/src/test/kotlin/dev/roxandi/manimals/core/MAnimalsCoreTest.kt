package dev.roxandi.manimals.core

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.core.module.ModuleException
import dev.roxandi.manimals.engine.config.ScalarNode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.plugin.PluginMock
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

private const val HORSE = "body: { type: HORSE, movement: ground }\n"

private class RecordingModule(
    id: String,
    override val requires: Set<NamespacedId> = emptySet(),
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of(id)
    var loaded: Registries? = null
    var enabled: ContentSnapshot? = null
    var reloaded: ContentSnapshot? = null
    var disabled: Boolean = false

    override fun onLoad(registries: Registries) {
        loaded = registries
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        enabled = snapshot
    }

    override fun onReload(snapshot: ContentSnapshot) {
        reloaded = snapshot
    }

    override fun onDisable() {
        disabled = true
    }
}

class MAnimalsCoreTest {
    @TempDir
    lateinit var root: Path

    private lateinit var plugin: PluginMock
    private val logs = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin("MAnimals")
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun core() = MAnimalsCore(plugin, root) { logs += it }

    private fun file(
        path: String,
        text: String,
    ) {
        val target = root.resolve(path)
        target.parent?.createDirectories()
        target.writeText(text)
    }

    @Test
    fun `modules load in order and their registries freeze`() {
        val a = RecordingModule("a")
        val b = RecordingModule("b", requires = setOf(NamespacedId.of("a")))
        val core = core()
        core.onLoad(listOf(b, a))

        assertEquals(listOf(a, b), core.modules.all())
        assertEquals(listOf(a, b), core.modules().all())
        assertTrue(a.loaded === core.registries)
        assertTrue(b.loaded === core.registries)
        assertTrue(core.registries.moduleData.isFrozen)
    }

    @Test
    fun `a requires cycle fails the load with a clear message`() {
        val a = RecordingModule("a", requires = setOf(NamespacedId.of("b")))
        val b = RecordingModule("b", requires = setOf(NamespacedId.of("a")))
        val core = core()
        val error = assertThrows<ModuleException> { core.onLoad(listOf(a, b)) }
        assertEquals("requires cycle: manimals:a -> manimals:b -> manimals:a", error.message)
    }

    @Test
    fun `enable publishes the snapshot and gives it to the modules`() {
        file("species/horse.yml", HORSE)
        val module = RecordingModule("a")
        val core = core()
        core.onLoad(listOf(module))
        assertEquals(0, core.revision)
        core.onEnable()

        assertEquals(1, core.revision)
        assertEquals(1, module.enabled?.revision)
        assertNull(module.reloaded)
        assertNotNull(core.animals())
        assertNotNull(core.species())
        assertNotNull(core.spawner())
        assertEquals(core.modules, core.modules())
        assertNotNull(core.clock)
        assertNotNull(core.scheduler)
        assertTrue(logs.any { "content revision 1" in it }, logs.toString())
    }

    @Test
    fun `an empty folder still enables the plugin`() {
        val module = RecordingModule("a")
        val core = core()
        core.onLoad(listOf(module))
        core.onEnable()
        assertEquals(1, core.snapshot()?.revision)
        assertEquals(1, module.enabled?.revision)
    }

    @Test
    fun `a failed reload keeps the snapshot and does not reload the modules`() {
        file("species/horse.yml", HORSE)
        val module = RecordingModule("a")
        val core = core()
        core.onLoad(listOf(module))
        core.onEnable()

        file("species/broken.yml", "a: [b\n")
        val report = core.reload()
        assertTrue(report.failed)
        assertEquals(1, core.snapshot()?.revision)
        assertNull(module.reloaded)
        assertTrue(logs.any { "reload failed" in it }, logs.toString())
    }

    @Test
    fun `a good reload gives the new snapshot to the modules`() {
        val module = RecordingModule("a")
        val core = core()
        core.onLoad(listOf(module))
        core.onEnable()
        file("species/horse.yml", HORSE)

        val report = core.reload()
        assertFalse(report.failed)
        assertEquals(2, core.snapshot()?.revision)
        assertEquals(2, module.reloaded?.revision)
        assertTrue(logs.any { "reload ok" in it }, logs.toString())
        assertNull(core.validate().snapshot)
        assertEquals(2, core.snapshot()?.revision)
    }

    @Test
    fun `the core reads the constants of config yml`() {
        file("config.yml", "constants: { egg: minecraft:egg }\n")
        file("species/duck.yml", HORSE + "name: '${'$'}{egg}'\n")
        val core = core()
        core.onLoad(emptyList())
        core.onEnable()
        val name =
            core
                .snapshot()
                ?.files
                ?.get("species/duck")
                ?.get("name") as? ScalarNode
        assertEquals("minecraft:egg", name?.value)
    }

    @Test
    @Tag("R-SIM-08")
    fun `storage flush of config yml sets how often animals are saved`() {
        val core = core()
        core.onLoad(emptyList())
        core.onEnable()
        assertEquals(600, core.snapshot()?.flushPeriod)

        file("config.yml", "storage: { flush: 2m }\n")
        assertFalse(core.reload().failed)
        assertEquals(2_400, core.snapshot()?.flushPeriod)

        listOf("0s", "often").forEach {
            file("config.yml", "storage: { flush: $it }\n")
            assertTrue(core.reload().failed)
            assertEquals(2_400, core.snapshot()?.flushPeriod)
        }
    }

    @Test
    fun `disable reaches every module`() {
        val module = RecordingModule("a")
        val core = core()
        core.onLoad(listOf(module))
        core.onEnable()
        core.onDisable()
        assertTrue(module.disabled)
    }
}
