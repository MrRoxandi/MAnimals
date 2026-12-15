package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.ContentFile
import dev.roxandi.manimals.core.content.ContentLoader
import dev.roxandi.manimals.core.content.ContentSource
import dev.roxandi.manimals.core.content.FileOrigin
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.quill.core.SchemaRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val GROUND = "body: { type: HORSE, movement: ground }\n"

class ReproductionCompilerTest {
    @Test
    fun `egg reproduction and hybrids compile with every option`() {
        val yaml =
            GROUND +
                """
                sterile: false
                hybrids: { horse: mule, 'mock:ass': mule }
                reproduction:
                  type: eggs
                  min_hunger: 20
                  clutch: 3
                  cooldown: { female: 2m, male: 1m }
                  seasons: [spring]
                  pairing_item: minecraft:wheat
                  castration_item: minecraft:shears
                  pairing_radius: 6
                  inbreeding_penalty: 0.5
                  imprinting: { radius: 4, trust: 30 }
                  incubation: { duration: 5m, cold_limit: 1m, needs_warmth: true, warmth: [minecraft:campfire], egg: minecraft:egg }
                """.trimIndent()
        val reproduction = checkNotNull(species(load(mapOf("species/hen.yml" to yaml)), "hen").reproduction)
        val incubation = checkNotNull(reproduction.incubation)
        assertEquals(3, incubation.clutch)
        assertTrue(incubation.needsWarmth)
        assertEquals(4.0, incubation.imprintRadius)
        assertEquals(setOf("spring"), reproduction.seasons)
        assertEquals(0.5, reproduction.inbreedingPenalty)
        assertEquals(6.0, reproduction.pairingRadius)
    }

    @Test
    fun `live reproduction reads its gestation as a map or a duration and a single cooldown`() {
        val map = GROUND + "reproduction: { type: live, gestation: { duration: 10m, hunger_mult: 2 }, cooldown: 1m }"
        val horse = checkNotNull(species(load(mapOf("species/horse.yml" to map)), "horse").reproduction)
        assertEquals(2.0, horse.hungerMultiplier)
        assertEquals(horse.femaleCooldown, horse.maleCooldown)
        val plain = GROUND + "reproduction: { type: live, gestation: 10m }"
        assertEquals(
            1.0,
            checkNotNull(species(load(mapOf("species/horse.yml" to plain)), "horse").reproduction).hungerMultiplier,
        )
        val days = GROUND + "reproduction: { type: eggs, incubation: { days: 2 } }"
        assertEquals(
            48_000L,
            checkNotNull(species(load(mapOf("species/horse.yml" to days)), "horse").reproduction?.incubation).duration,
        )
        val zero = GROUND + "reproduction: { type: live, gestation: 10m, cooldown: 0 }"
        assertEquals(
            0L,
            checkNotNull(species(load(mapOf("species/horse.yml" to zero)), "horse").reproduction).femaleCooldown,
        )
    }

    @Test
    fun `reproduction that cannot work is reported`() {
        val broken =
            listOf(
                "reproduction: { type: live }",
                "reproduction: { type: live, gestation: 0 }",
                "reproduction: { type: eggs }",
                "reproduction: { type: eggs, incubation: { duration: 0 } }",
                "reproduction: { type: live, gestation: 10m, min_hunger: 500 }",
                "reproduction: { type: live, gestation: 10m, pairing_radius: -1 }",
                "hybrids: { horse: 'bad id!' }\nreproduction: { type: live, gestation: 10m }",
                "hybrids: { 'bad key!': mule }",
            )
        for (extra in broken) {
            val report = load(mapOf("species/horse.yml" to GROUND + extra))
            assertTrue(report.diagnostics.isNotEmpty() || report.failed, extra)
        }
    }

    @Test
    fun `diseases compile with risk factors, contagion, symptoms and cure`() {
        val yaml =
            GROUND +
                """
                diseases:
                  flu:
                    daily_risk: 0.1
                    immunity: 0.2
                    immunity_penalty: 0.5
                    risk: { crowd_radius: 4, crowd_limit: 3, crowding: 2, dirty_above: 0.5, dirt: 2, hungry_below: 30, hunger: 2, seasons: { winter: 3, summer: 0.5 } }
                    contagion: { interval: 1m, radius: 3, chance: 0.5 }
                    symptoms: { interval: 30s, damage: 1 }
                    cure: { item: minecraft:honey_bottle, chance: 0.5, vet_mult: 2 }
                  plain: {}
                """.trimIndent()
        val diseases = species(load(mapOf("species/horse.yml" to yaml)), "horse").diseases
        val flu = diseases.getValue("flu")
        assertEquals(3, flu.risk.crowdLimit)
        assertEquals(mapOf("winter" to 3.0, "summer" to 0.5), flu.risk.seasons)
        assertEquals(2.0, flu.cure?.vetMultiplier)
        assertEquals(3.0, flu.contagion?.radius)
        assertEquals(1.0, flu.symptoms?.damage)
        assertNull(diseases.getValue("plain").cure)
        val noCure = GROUND + "diseases: { flu: { cure: { item: nothing } } }"
        assertNull(species(load(mapOf("species/horse.yml" to noCure)), "horse").diseases.getValue("flu").cure)
    }

    @Test
    fun `invalid disease settings are reported`() {
        val broken =
            listOf(
                "diseases: { 'bad id!': {} }",
                "diseases: { flu: { contagion: { interval: 0, radius: 1 } } }",
                "diseases: { flu: { symptoms: { interval: 0, damage: 1 } } }",
                "diseases: { flu: { symptoms: { interval: 1m, damage: -1 } } }",
                "diseases: { flu: { risk: { crowding: -2 } } }",
                "diseases: { flu: { immunity_penalty: -1 } }",
            )
        for (extra in broken) {
            val report = load(mapOf("species/horse.yml" to GROUND + extra))
            assertTrue(report.diagnostics.isNotEmpty() || report.failed, extra)
        }
    }

    private fun load(files: Map<String, String>): LoadReport {
        val source =
            ContentSource {
                files.map { (path, text) ->
                    val name = path.substringAfter('/').removeSuffix(".yml")
                    ContentFile(path.substringBefore('/'), name, text, FileOrigin.SERVER)
                }
            }
        val schemas = SchemaRegistry(GAME_VALUES) { false }.apply { registerSpecies() }
        return ContentLoader(listOf(source), schemas, SpeciesCompiler { false }).reload()
    }

    private fun species(
        report: LoadReport,
        id: String,
    ): CompiledSpecies {
        assertTrue(!report.failed, report.diagnostics.toString())
        return checkNotNull(report.snapshot?.species?.get(NamespacedId.of(id)))
    }
}
