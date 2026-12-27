package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.testkit.Fixtures
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

@Tag("validateContent")
internal class QuickstartTest {
    private lateinit var plugin: MAnimalsPlugin

    @BeforeEach
    fun start() {
        MockBukkit.mock()
        plugin = MockBukkit.load(MAnimalsPlugin::class.java)
    }

    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `clean quickstart exposes starter orders and installed capabilities in generated references`() {
        val commands = MaCommands(plugin.core, plugin.server)
        val sender = plugin.server.consoleSender
        val snapshot = checkNotNull(plugin.core.snapshot())
        assertEquals(setOf("legacy", "companion"), snapshot.profiles.keys)
        assertTrue(commands.handle(sender, "doctor").any { "populations=[]" in it })
        val report = commands.handle(sender, "validate --profile companion")
        val cat = report.single { "manimals:cat (" in it && "command handlers=" in it }
        assertTrue("handlers=[follow, stay, sit, home, guard, pet, play] unhandled=[]" in cat, cat)
        commands.handle(sender, "schema export")
        val schema = plugin.dataFolder.resolve(".schema/profiles.json").readText()
        commands.handle(sender, "docs export")
        val reference = plugin.dataFolder.resolve("docs/dsl.md").readText()
        val flags = reference.substringAfter("## Profile capabilities").substringBefore("\n## ")
        for (capability in snapshot.profiles.getValue("companion").capabilities) {
            assertTrue("- `$capability`" in flags, capability)
        }
        for (name in listOf("pet", "play")) {
            assertTrue("\"$name\"" in schema, name)
            assertTrue("`command{name=$name}` — requires policies.command-trust.$name" in reference, name)
        }
        for (word in listOf("flock", "roost", "player_group")) {
            assertTrue(reference.lines().any { "`$word(" in it && "supported" in it }, word)
        }
    }

    @Test
    fun `unmodified square market and dairy examples load alongside the starter`() {
        val examples = Fixtures.all()
        val recipes =
            listOf(
                "profiles/ambient.yml",
                "populations/city_square.yml",
                "profiles/stray.yml",
                "populations/market.yml",
                "profiles/farm.yml",
                "species/cow.yml",
            )
        for (file in recipes) {
            val destination = plugin.dataFolder.resolve(file)
            destination.parentFile.mkdirs()
            destination.writeText(examples.getValue("optional/$file"))
        }
        val populations = plugin.core.populations()
        val pending = plugin.core.validate()
        assertTrue(pending.diagnostics.isEmpty(), pending.diagnostics.toString())
        assertTrue(populations.list().isEmpty())
        val report = plugin.core.reload()
        assertTrue(report.diagnostics.isEmpty(), report.diagnostics.toString())
        val snapshot = checkNotNull(report.snapshot)
        assertEquals(setOf("legacy", "companion", "ambient", "stray", "farm"), snapshot.profiles.keys)
        val farm = snapshot.profiles.getValue("farm")
        assertTrue(listOf("genetics", "health", "needs", "products").all(farm::allows))
        assertTrue("milk" in snapshot.species.getValue(NamespacedId.of("cow")).products)
        assertTrue(snapshot.profiles.getValue("stray").allowAdoption)
        assertEquals(setOf("market", "city_square"), populations.list().map { it.area }.toSet())
        val market = checkNotNull(populations.inspect("market"))
        assertEquals("manimals:cat", market.species)
        assertEquals(1, market.maximum)
        val square = checkNotNull(populations.inspect("city_square"))
        assertEquals("manimals:pigeon", square.species)
        assertEquals(12, square.target)
    }
}
