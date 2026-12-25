package dev.roxandi.manimals.core

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.core.module.ModuleException
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.model.AnimationSettings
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
    private val cores = mutableListOf<MAnimalsCore>()

    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin("MAnimals")
    }

    @AfterEach
    fun tearDown() {
        cores.forEach { it.onDisable() }
        cores.clear()
        MockBukkit.unmock()
    }

    private fun core() = MAnimalsCore(plugin, root) { logs += it }.also { cores += it }

    private fun file(
        path: String,
        text: String,
    ) {
        val target = root.resolve(path)
        target.parent?.createDirectories()
        target.writeText(text)
    }

    @Test
    fun `disabled modules and their dependants never register`() {
        file("modules/taming.yaml", "enabled: false")
        val taming = RecordingModule("taming")
        val ownership = RecordingModule("ownership", setOf(taming.id))
        val pet = RecordingModule("pet", setOf(ownership.id))
        val herd = RecordingModule("herd")
        val core = core()
        core.onLoad(listOf(pet, ownership, taming, herd))
        assertEquals(listOf(herd), core.modules.all())
        assertNull(taming.loaded)
        assertNull(pet.loaded)
        assertTrue(logs.any { "ownership" in it && "taming" in it })
    }

    @Test
    fun `module settings merge by key and invalid updates preserve the snapshot`() {
        file("config.yml", "feeding: {satiety: 10, weight: 0.1}")
        file("modules/feeding.yaml", "enabled: true\nfeeding: {satiety: 30}")
        val core = core()
        core.onLoad(emptyList())
        core.onEnable()
        val before = requireNotNull(core.snapshot())
        assertEquals(30.0, before.feeding.satiety)
        assertEquals(0.1, before.feeding.weight)
        for (invalid in listOf("enabled: 'false'", "enabled: true\ndb: {}", "enabld: true", "enabled: [")) {
            file("modules/feeding.yaml", invalid)
            assertTrue(core.reload().failed, invalid)
            assertTrue(before === core.snapshot())
        }
        file("modules/feeding.yaml", "enabled: false\nfeeding: {satiety: 15}")
        assertEquals(
            15.0,
            core
                .reload()
                .snapshot
                ?.feeding
                ?.satiety,
        )
        assertTrue(logs.any { "feeding" in it && "restart" in it })
    }

    @Test
    @org.junit.jupiter.api.Tag("R-COS-07")
    fun `only valid fits are published and a broken override keeps the previous catalog`() {
        file("species/horse.yml", HORSE + "cosmetic_slots: { head: { bone: 'cos#head' } }")
        file("species/pony.yml", HORSE)
        file(
            "cosmetics/bow.yml",
            "items: [minecraft:paper]\nslot: head\nrender: {default: {mode: attach, model: bow}}",
        )
        val core = core()
        core.onLoad(emptyList())
        core.onEnable()
        val args = listOf("tune", "bow", "horse", "0", "1", "0", "1.5")
        assertFalse(core.tune(emptyList()))
        assertFalse(core.tune(listOf("reset") + args.drop(1)))
        assertFalse(core.tune(args.map { if (it == "bow") "unknown" else it }))
        assertFalse(core.tune(args.map { if (it == "horse") "unknown" else it }))
        assertFalse(core.tune(args.map { if (it == "horse") "pony" else it }))
        assertTrue(core.tune(args))
        assertTrue(
            core
                .cosmeticCatalog()
                .getValue("bow")
                .effects.fits
                .isEmpty(),
        )
        assertFalse(core.reload().failed)
        val bow = core.cosmeticCatalog().getValue("bow")
        assertEquals(
            1.5,
            bow.effects.fits
                .getValue("horse")
                .scale,
        )
        file("data/cosmetic-fits.properties", "bow\\:horse=broken")
        assertTrue(core.reload().failed)
        assertTrue(bow === core.cosmeticCatalog().getValue("bow"))
    }

    @Test
    fun `behavior resolves the registered placeholder provider before the fallback`() {
        val core = core()
        val provider =
            object : dev.roxandi.manimals.api.providers.PlaceholderProvider {
                override val id = NamespacedId.of("placeholderapi")

                override fun replace(
                    text: String,
                    player: org.bukkit.entity.Player?,
                ) = "resolved"
            }
        core.registries.placeholderProviders.register(provider)
        core.onLoad(emptyList())
        assertEquals("resolved", core.behaviorPlaceholders().replace("%test%", null))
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
    fun `animation of config yml sets the speeds, the variants and the timeout`() {
        val core = core()
        core.onLoad(emptyList())
        core.onEnable()
        assertEquals(AnimationSettings(), core.snapshot()?.animation)

        file(
            "config.yml",
            "animation: { walk_speed: 0.5, run_speed: 4, idle_variants: { every: 1s..2s }, anim_timeout: 5s }\n",
        )
        assertFalse(core.reload().failed)
        val set = AnimationSettings(0.5, 4.0, ValueRange(Ticks(20), Ticks(40)), Ticks(100))
        assertEquals(set, core.snapshot()?.animation)

        listOf(
            "walk_speed: fast",
            "run_speed: -1",
            "idle_variants: { every: 0s..2s }",
            "idle_variants: { every: often }",
            "anim_timeout: long",
        ).forEach {
            file("config.yml", "animation: { $it }\n")
            assertTrue(core.reload().failed, it)
        }
        assertEquals(set, core.snapshot()?.animation)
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
