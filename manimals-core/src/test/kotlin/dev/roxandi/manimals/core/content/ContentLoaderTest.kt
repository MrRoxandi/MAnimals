package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.DamagePolicy
import dev.roxandi.manimals.api.ForagePolicy
import dev.roxandi.manimals.api.LodPolicy
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.module.ModuleRegistry
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.quill.core.SchemaRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

class ContentLoaderTest {
    @TempDir
    lateinit var root: Path

    private val log = mutableListOf<String>()

    private fun file(
        path: String,
        text: String,
    ) {
        val target = root.resolve(path)
        target.parent?.createDirectories()
        target.writeText(text.trimIndent() + "\n")
    }

    private fun loader(
        sources: List<ContentSource> = listOf(DirectoryContentSource(root)),
        schemas: SchemaRegistry = SchemaRegistry(GAME_VALUES, hasFeature = { false }),
        compiler: ContentCompiler = ContentCompiler { _, _ -> emptyMap() },
        config: () -> String? = { null },
    ) = ContentLoader(sources, schemas, compiler, config) { log += it }

    private fun value(
        report: LoadReport,
        key: String,
        field: String,
    ) = (
        report.snapshot
            ?.files
            ?.get(key)
            ?.get(field) as? ScalarNode
    )?.value

    @Test
    fun `ambiguous gestures and malformed interactions keep the published routes`() {
        val route = "{profile: legacy, gesture: sneak, item: minecraft:brush, action: brush}"
        var config = "rp: {interactions: [$route]}"
        val loader = loader(config = { config })
        val previous = checkNotNull(loader.reload().snapshot)
        for (invalid in listOf(
            "$route, $route",
            route.replace("legacy", "unknown"),
            route.replace("sneak", "offhand"),
            route.replace("minecraft:brush", "brush"),
            route.replace("brush}", "shoe}"),
            route.replace("}", ", cooldown_ticks: -1}"),
            route.replace("}", ", permision: op}"),
        )) {
            config = "rp: {interactions: [$invalid]}"
            assertTrue(loader.reload().failed, invalid)
            assertTrue(loader.snapshot() === previous)
        }
    }

    @Test
    fun `routes and travel publish together and malformed routes preserve manual control`() {
        var config =
            """
            whistle: {on_travel: true}
            rp:
              interactions:
                - profile: legacy
                  gesture: click
                  item: minecraft:book
                  action: inspect
                  permission: clinic.staff
                  emote: clinic.inspect
                  zone: neck
                  cooldown_ticks: 0
            """.trimIndent()
        val loader = loader(config = { config })
        val snapshot = checkNotNull(loader.reload().snapshot)
        assertTrue(snapshot.recallOnTravel)
        val route = snapshot.interactions.single()
        assertEquals("clinic.staff", route.permission)
        assertEquals("neck", route.zone)
        assertEquals("clinic.inspect", route.emote)
        assertEquals(0L, route.cooldownTicks)
        val good = config
        for (invalid in listOf(
            "rp: {interactions: {}}",
            "rp: {interactions: [1]}",
            "whistle: {on_travel: automatic}",
            good.replace("minecraft:book", "minecraft:air"),
            good.replace("minecraft:book", "minecraft:unknown"),
            good.replace("minecraft:book", "missing:item"),
            good.replace("clinic.staff", "[clinic.staff]"),
            good.replace("clinic.staff", "not a node"),
            good.replace("cooldown_ticks: 0", "cooldown_ticks: 9999999999"),
        )) {
            config = invalid
            assertTrue(loader.reload().failed, invalid)
            assertTrue(loader.snapshot() === snapshot)
        }
        config = "whistle: {on_travel: false}"
        val manual = checkNotNull(loader.reload().snapshot)
        assertFalse(manual.recallOnTravel)
        assertTrue(manual.interactions.isEmpty())
    }

    @Test
    fun `a partial profile reload never replaces the valid snapshot`() {
        file("profiles/chosen.yml", "capabilities: {behavior: true}")
        val loader = loader()
        val previous = checkNotNull(loader.reload().snapshot)
        for (invalid in listOf(
            "capabilities: {junk: true}",
            "capabilities: {pet: true}",
            "capabilities: {needs: 1}",
            "capabilities: {}\npolicies: {damage: unchecked}",
            "capabilities: {}\npolicies: {adoption: automatic}",
            "capabilities: {}\npolicies: {departure: dismiss}",
            "capabilities: {}\npolicies: {recovery-ticks: 30}",
            "capabilities: {}\npolicies: {whistle-trust: 101}",
            "extends: chosen\ncapabilities: {}",
            "capabilities: {}\nspecies: [missing]",
            "capabilities: {}\nlifecycle: ephemeral\npolicies: {max-active-per-owner: 1}",
        )) {
            file("profiles/second.yml", invalid)
            assertTrue(loader.reload().failed, invalid)
            assertTrue(loader.snapshot() === previous)
        }
    }

    @Test
    fun `companion thresholds include both endpoints and false flags grant nothing`() {
        file(
            "profiles/companion.yml",
            """
            id: companion
            lifecycle: persistent
            capabilities: {taming: true, ownership: true, pet: true, behavior: true, needs: false}
            policies:
              damage: safe
              forage: full
              lod: owner
              offline-simulation: paused
              summon: same-world-safe
              command-trust: {follow: 0, sit: 100}
              whistle-trust: 12.5
              start-trust: 0
              max-active-per-owner: 1
            """,
        )
        val loader = loader()
        val policy = checkNotNull(loader.reload().snapshot).profiles.getValue("companion")
        assertEquals(setOf("taming", "ownership", "pet", "behavior"), policy.capabilities)
        assertEquals(DamagePolicy.SAFE, policy.damage)
        assertEquals(ForagePolicy.FULL, policy.forage)
        assertEquals(LodPolicy.OWNER, policy.lod)
        assertTrue(policy.pauseOffline && policy.allowRecall)
        assertEquals(mapOf("follow" to 0.0, "sit" to 100.0), policy.commandTrust)
        assertEquals(12.5, policy.whistleTrust)
        assertEquals(0.0, policy.startTrust)
        assertEquals(1, policy.maxActivePerOwner)
        assertEquals(listOf("profile companion: behavior, ownership, pet, taming"), loader.validate().matrix)
    }

    @Test
    fun `invalid profile shapes and unsafe combinations identify the offending file`() {
        val loader = loader()
        val cases =
            mapOf(
                "policies: {}" to "needs capabilities",
                "capabilities: [pet]" to "capabilities must be a mapping",
                "capabilities: {growth: []}" to "expected true or false",
                "capabilities: {needs: true, 'manimals:needs': false}" to "repeated capability",
                "capabilities: {taming: true}" to "taming requires ownership",
                "capabilities: {cosmetics: true}\nlifecycle: ephemeral" to "ephemeral animals",
                "capabilities: {}\nspecies: []" to "non-empty list",
                "capabilities: {}\nspecies: horse" to "non-empty list",
                "capabilities: {}\nspecies: [other:horse]" to "unknown species other:horse",
                "capabilities: {}\npolicies: {command-trust: {sit: 2}}" to "command-trust requires pet",
                "capabilities: {}\npolicies: {start-trust: 2}" to "start-trust requires taming",
                "capabilities: {}\npolicies: {summon: same-world-safe}" to "recall require ownership",
            )
        for ((text, expected) in cases) {
            file("profiles/test.yml", text)
            val result = loader.reload()
            assertTrue(result.failed, text)
            assertTrue(result.diagnostics.any { it.pos.file == "profiles/test.yml" && expected in it.message }, text)
        }
    }

    @Test
    fun `invalid policy values never fall back to permissive defaults`() {
        val loader = loader()
        val flags = "capabilities: {taming: true, ownership: true, behavior: true, pet: true}"
        for (invalid in listOf(
            "summon: anywhere",
            "offline-simulation: sometimes",
            "lod: unlimited",
            "forage: destructive",
            "whistle-trust: -1",
            "start-trust: unknown",
            "command-trust: {sit: []}",
            "command-trust: {jump: 1}",
            "command-trust: 0",
            "max-active-per-owner: 0",
            "departure: invalid",
            "recovery-ticks: 0",
            "max-active-per-owner: 1.5",
            "max-active-per-owner: []",
        )) {
            file("profiles/test.yml", "$flags\npolicies: {$invalid}")
            val result = loader.reload()
            assertTrue(result.failed, invalid)
            assertTrue(result.diagnostics.any { it.code == DiagnosticCode.WRONG_VALUE && it.pos.line == 2 }, invalid)
        }
    }

    @Test
    fun `an unavailable owner module removes dependent powers without changing legacy taming`() {
        val registry = ModuleRegistry()
        for (name in listOf("taming", "ownership", "pet", "storage", "adapter/inventory")) {
            registry.register(
                object : AnimalModule {
                    override val id = NamespacedId.of(name)
                },
            )
        }
        registry.loaded(registry.resolve())
        file("modules/ownership.yaml", "enabled: false")
        file(
            "profiles/pet.yml",
            """
            capabilities: {taming: true, ownership: true, pet: true, behavior: true, storage: true, card: true}
            policies: {summon: same-world-safe}
            """,
        )
        val loader =
            ContentLoader(
                listOf(DirectoryContentSource(root)),
                SchemaRegistry(GAME_VALUES, hasFeature = { false }),
                modules = ModuleFiles(root) {},
                implementations = registry,
            )
        val profiles = checkNotNull(loader.reload().snapshot).profiles
        val pet = profiles.getValue("pet")
        assertEquals(setOf("behavior", "card"), pet.capabilities)
        assertFalse(pet.allowRecall)
        assertTrue(profiles.getValue("legacy").allows("taming"))
        assertFalse(profiles.getValue("legacy").allowRecall)
    }

    @Test
    fun `non mapping settings keep the published snapshot`() {
        var text = "storage: {flush: 30s}"
        val loader = loader(config = { text })
        val previous = checkNotNull(loader.reload().snapshot)
        for (invalid in listOf("- storage", "false", "42")) {
            text = invalid
            assertTrue(loader.reload().failed)
            assertTrue(loader.snapshot() === previous)
        }
    }

    @Test
    fun `an empty folder is a valid snapshot`() {
        val report = loader().reload()
        assertFalse(report.failed)
        assertEquals(1, report.snapshot?.revision)
        assertTrue(report.snapshot?.files?.isEmpty() == true)
    }

    @Test
    fun `explicit seats warn without blocking the species`() {
        file("species/horse.yml", "body: { type: HORSE }\nriding: { seats: [seat#rider] }")
        val report = loader().reload()
        assertFalse(report.failed)
        assertTrue(report.diagnostics.any { "riding.seats" in it.message })
    }

    @Test
    fun `a species is merged with its template`() {
        file("templates/base.yml", "name: base\nbody: { type: HORSE }")
        file("species/horse.yml", "extends: base\nname: horse")
        val report = loader().reload()
        assertTrue(!report.failed, report.diagnostics.toString())
        assertEquals("horse", value(report, "species/horse", "name"))
        assertEquals(1, report.snapshot?.revision)
    }

    @Test
    fun `a file of a later source wins`() {
        val server = root.resolve("server")
        val pack = root.resolve("pack")
        val loader =
            loader(
                sources =
                    listOf(
                        DirectoryContentSource(pack, FileOrigin.PACK),
                        DirectoryContentSource(server, FileOrigin.SERVER),
                    ),
            )
        val packFile = pack.resolve("species/horse.yml")
        packFile.parent.createDirectories()
        packFile.writeText("name: pack\n")
        val serverFile = server.resolve("species/horse.yml")
        serverFile.parent.createDirectories()
        serverFile.writeText("name: server\n")
        val report = loader.reload()
        assertEquals("server", value(report, "species/horse", "name"))
    }

    @Test
    fun `curves of a later source replace the same names and keep the others`() {
        file("pack/curves.yml", "bite: [[0, 0], [1, 1]]\nkick: [[0, 0], [1, 2]]")
        file("server/curves.yml", "bite: [[0, 5], [1, 5]]")
        val sources = listOf("pack", "server").map { DirectoryContentSource(root.resolve(it)) }

        val curves = loader(sources = sources).reload().snapshot!!.curves

        assertEquals(5.0, curves.getValue("bite").at(0.5))
        assertEquals(1.0, curves.getValue("kick").at(0.5))
    }

    @Test
    fun `a broken curve keeps the old snapshot and names its place`() {
        file("curves.yml", "bite: [[0, 0], [1, 1]]")
        val loader = loader()
        loader.reload()
        file("curves.yml", "bite: [[1, 0], [0, 1]]")

        val report = loader.reload()

        assertTrue(report.failed)
        assertEquals(
            "curves.yml:1:16",
            report.diagnostics
                .single()
                .pos
                .toString(),
        )
        assertEquals(setOf("bite"), loader.snapshot()?.curves?.keys)
    }

    @Test
    fun `a curves file with the other extension is reported`() {
        file("curves.yaml", "bite: [[0, 0], [1, 1]]")

        val report = loader().reload()

        assertEquals(
            "curves.yaml:1:1",
            report.diagnostics
                .single()
                .pos
                .toString(),
        )
        assertTrue(report.snapshot!!.curves.isEmpty())
    }

    @Test
    fun `a broken yaml keeps the old snapshot and is logged`() {
        file("species/horse.yml", "name: horse")
        val loader = loader()
        assertEquals(1, loader.reload().snapshot?.revision)

        file("species/broken.yml", "a: [b")
        val failed = loader.reload()
        assertTrue(failed.failed)
        assertEquals(listOf("QL-CFG-001"), failed.diagnostics.map { it.code.id }.distinct())
        assertEquals(1, loader.snapshot()?.revision)
        assertTrue(log.any { "QL-CFG-001" in it }, log.toString())
    }

    @Test
    fun `a warning is published and written to the log`() {
        val schemas = SchemaRegistry(GAME_VALUES, hasFeature = { false })
        schemas.schema("species") { key("name", text()) }
        file("species/horse.yml", "name: horse\nnmae: typo")
        val report = loader(schemas = schemas).reload()
        assertFalse(report.failed)
        assertTrue(report.diagnostics.any { it.code == DiagnosticCode.UNKNOWN_KEY })
        assertTrue(log.any { "warning QL-CFG-020" in it }, log.toString())
    }

    @Test
    fun `a missing template is an error with a position`() {
        file("species/horse.yml", "extends: lost\nname: horse")
        val report = loader().reload()
        assertTrue(report.failed)
        val found = report.diagnostics.first { it.code == dev.roxandi.quill.core.DiagnosticCode.TEMPLATE_NOT_FOUND }
        assertEquals("species/horse.yml", found.pos.file)
        assertEquals(1, found.pos.line)
    }

    @Test
    fun `validate runs the pipeline without publishing`() {
        file("species/horse.yml", "name: horse")
        val loader = loader()
        val report = loader.validate()
        assertFalse(report.failed)
        assertNull(report.snapshot)
        assertNull(loader.snapshot())

        loader.reload()
        assertEquals(1, loader.snapshot()?.revision)
        assertNull(loader.validate().snapshot)
        assertEquals(1, loader.snapshot()?.revision)
    }

    @Test
    fun `a compiler sees the concrete files without errors and can fail the load`() {
        file("species/horse.yml", "name: horse")
        file("species/base.yml", "abstract: true")
        file("species/other.yml", "id: wrong")
        file("behaviors/grazer.yml", "id: grazer")
        val seen = mutableListOf<String>()
        val report =
            loader(
                compiler =
                    ContentCompiler { files, diagnostics ->
                        seen += files.keys
                        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "no", SourcePos("x", 1, 1))
                        emptyMap()
                    },
            ).reload()
        assertEquals(setOf("species/horse", "behaviors/grazer"), seen.toSet())
        assertTrue(report.diagnostics.any { it.code == DiagnosticCode.ID_MISMATCH })
        assertTrue(report.failed)
        assertNull(report.snapshot)
    }

    @Test
    fun `an unreadable source is a diagnostic, not an exception`() {
        val report = loader(sources = listOf(ContentSource { throw IOException("denied") })).reload()
        assertTrue(report.failed)
        assertEquals(1, report.diagnostics.size)
        assertTrue("denied" in report.diagnostics.single().message)
    }

    @Test
    fun `every category is a part of the snapshot`() {
        file("cosmetics/saddle.yml", "slot: saddle\nrender: { horse: ~, default: { mode: part, part: a/b } }")
        file("behaviors/base.yml", "id: base")
        val report = loader().reload()
        assertNotNull(report.snapshot)
        assertEquals(setOf("cosmetics/saddle", "behaviors/base"), report.snapshot?.files?.keys)
        val render =
            report.snapshot
                ?.files
                ?.get("cosmetics/saddle")
                ?.get("render") as dev.roxandi.quill.core.MapNode
        assertEquals(dev.roxandi.quill.core.ScalarType.NULL, (render["horse"] as ScalarNode).type)
    }

    @Test
    fun `a constant of config yml fills a template`() {
        file("species/duck.yml", "name: '${'$'}{egg}'")
        val report =
            loader(sources = listOf(DirectoryContentSource(root)), config = {
                "constants: { egg: minecraft:egg }"
            }).reload()
        assertFalse(report.failed, report.diagnostics.toString())
        assertEquals("minecraft:egg", value(report, "species/duck", "name"))
    }

    @Test
    fun `a broken or unreadable config is a diagnostic`() {
        val broken = loader(config = { "constants: [a" }).reload()
        assertTrue(broken.failed)
        assertEquals(listOf("QL-CFG-001"), broken.diagnostics.map { it.code.id })

        val unreadable = loader(config = { throw IOException("denied") }).reload()
        assertTrue(unreadable.failed)
        assertTrue("denied" in unreadable.diagnostics.single().message)
    }

    @Test
    fun `a server without schemas says that keys are not checked`() {
        loader().reload()
        assertTrue(log.any { "keys are not checked" in it }, log.toString())
    }

    @Test
    fun `a folder without content categories is empty`() {
        Files.createDirectory(root.resolve("other"))
        assertTrue(
            loader()
                .reload()
                .snapshot
                ?.files
                ?.isEmpty() == true,
        )
    }
}
