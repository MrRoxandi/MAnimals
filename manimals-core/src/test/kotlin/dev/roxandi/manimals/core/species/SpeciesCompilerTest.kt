package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.AgingSpec
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.DropSpec
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.GrowthSpec
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.RidingSpec
import dev.roxandi.manimals.api.StageAppearance
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.core.content.ContentFile
import dev.roxandi.manimals.core.content.ContentLoader
import dev.roxandi.manimals.core.content.ContentSource
import dev.roxandi.manimals.core.content.FileOrigin
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.GoldenFile
import dev.roxandi.quill.core.SchemaRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val GROUND = "body: { type: HORSE, movement: ground }\n"

class VariantsTest {
    @Test
    fun `motion profile validates timings rates masks and marker payloads`() {
        fun loadProfile(text: String) =
            load(
                mapOf(
                    "species/bird.yml" to GROUND + "model: { profile: birds/dove }",
                    "animations/birds/dove.yml" to text,
                ),
            )

        val report =
            loadProfile(
                """
                speeds: { ground.walk: 2 }
                layers: { blink: { clip: blink, bones: [eye], priority: 3, interval: 3s } }
                transitions:
                  ground -> air: { animation: lift, duration: 1s, blend_in: 3t, blend_out: 4t }
                  default: { blend: 2t }
                markers:
                  lift:
                    7t: { event: up }
                    2t: { event: dust, particle: CLOUD, sound: bird }
                """.trimIndent(),
            )
        val profile = checkNotNull(species(report, "bird").profile)
        assertEquals(60, profile.layers.getValue("blink").interval)
        assertEquals(20, profile.transitions.getValue("ground -> air").duration)
        assertEquals(listOf("dust", "up"), profile.markers.getValue("lift").map { it.event })
        listOf(
            "speeds: { ground.walk: 0 }",
            "transitions: { default: { animation: forever } }",
            "transitions: { broken: { blend: 3t } }",
            "markers: { lift: { bad: { event: up } } }",
            "markers: { lift: { 3t: { event: up, particle: DUST } } }",
            "extends: missing",
        ).forEach { assertTrue(loadProfile(it).failed, it) }
    }

    @Test
    fun `profiles inherit clips by role and reject recursive parents and invalid masks`() {
        val files =
            mapOf(
                "species/bird.yml" to GROUND + "model: { profile: dove }",
                "animations/flight.yml" to "contexts: { air: { move: flap, idle: hover } }",
                "animations/dove.yml" to "extends: flight\ncontexts: { air: { idle: float } }",
            )
        val profile = checkNotNull(species(load(files), "bird").profile)
        assertEquals(mapOf("air.move" to "flap", "air.idle" to "float"), profile.roles)
        assertTrue(load(files + ("animations/flight.yml" to "extends: dove")).failed)
        assertTrue(load(files + ("animations/dove.yml" to "layers: { blink: { clip: blink, bones: [] } }")).failed)
    }

    @Test
    fun `common and breed variants can be inline or separate`() {
        val files =
            mapOf(
                "species/bird.yml" to
                    GROUND +
                    "variants: { gray: { weight: 3 } }\n" +
                    "breeds: { fan: { variants: { white: { weight: 2 } } } }",
                "variants/bird/black.yml" to "textures: ink",
                "variants/bird/fan/white.yml" to "stages: { adult: { model: dove } }",
            )
        val bird = species(load(files), "bird")
        assertEquals(setOf("gray", "black"), bird.variants.keys)
        val white =
            bird.breeds
                .getValue("fan")
                .variants
                .getValue("white")
        assertEquals(2.0, white.weight)
        assertEquals("dove", white.stages.getValue("adult").model)
        assertTrue(load(files + ("variants/bird/black.yml" to "weight: -1")).failed)
    }
}

class SpeciesTagsTest {
    @Test
    fun `version two removes inherited legacy tags and rejects new bare tags`() {
        val files =
            mapOf(
                "templates/base.yml" to "config-version: 1\ntags: [prey, herd]",
                "species/cow.yml" to GROUND + "config-version: 2\nextends: base\ntags-: ['#prey']",
            )
        assertEquals(setOf("herd"), species(load(files), "cow").tags)
        assertTrue(load(mapOf("species/cow.yml" to GROUND + "config-version: 2\ntags: [prey]")).failed)
    }

    @Test
    fun `legacy tags and inherited diets work alongside quoted tags`() {
        val report =
            load(
                mapOf(
                    "templates/base.yml" to "needs: { hunger: { decay: 3/h, diet: [grain, '#seeds'] } }",
                    "species/cow.yml" to GROUND + "extends: base\ntags: [prey, '#herd']",
                ),
            )
        val cow = species(report, "cow")
        assertEquals(setOf("prey", "herd"), cow.tags)
        assertEquals(listOf("grain", "seeds"), cow.needs.getValue(NamespacedId.of("hunger")).diet)
    }
}

private fun load(
    files: Map<String, String>,
    /** RoseLoot is there for the examples, one of which names one of its tables. */
    plugins: Set<String> = setOf("RoseLoot", "CraftEngine"),
): LoadReport {
    val source =
        ContentSource {
            files.map { (path, text) ->
                val name = path.substringAfter('/').removeSuffix(".yml")
                ContentFile(path.substringBefore('/'), name, text, FileOrigin.SERVER)
            }
        }
    val schemas = SchemaRegistry(GAME_VALUES) { it in plugins }.apply { registerSpecies() }
    return ContentLoader(listOf(source), schemas, SpeciesCompiler { it in plugins }).reload()
}

private fun examples() = Fixtures.all().filterKeys { it.startsWith("species/") || it.startsWith("templates/") }

private fun species(
    report: LoadReport,
    id: String,
): CompiledSpecies {
    assertTrue(!report.failed, report.diagnostics.toString())
    return checkNotNull(report.snapshot?.species?.get(NamespacedId.of(id)))
}

class SpeciesCompilerTest {
    private fun dump(species: CompiledSpecies): String =
        buildString {
            appendLine("id: ${species.id}")
            appendLine("name: ${species.name}")
            appendLine("body: ${species.body}")
            appendLine("movement: ${species.movement}")
            species.stages.forEach { appendLine("stage: $it") }
            appendLine("modules: ${species.modules}")
            appendLine("animations: ${species.animations}")
            appendLine("fallback: ${species.animationFallback}")
            appendLine("tags: ${species.tags}")
            species.personality.forEach { (name, mean) -> appendLine("personality $name: $mean") }
            species.genes.forEach { (name, gene) -> appendLine("gene $name: $gene") }
            species.breeds.values.forEach { appendLine("breed: $it") }
            species.cosmeticSlots.forEach { (name, slot) -> appendLine("slot $name: $slot") }
            appendLine("growth: ${species.growth}")
            appendLine("aging: ${species.aging}")
            appendLine("max attached: ${species.maxAttached}")
            appendLine("removed goals: ${species.removedGoals.map { it.value }}")
        }

    @Test
    @Tag("R-HLTH-05")
    fun `drops compile with their amount, chance and cause, and a loot table is kept`() {
        val report =
            load(
                mapOf(
                    "species/cow.yml" to
                        GROUND +
                        """
                        drops:
                          diseased_mult: 0.5
                          entries:
                            - { item: minecraft:beef, amount: 1..3, chance: 0.8, causes: [player, predator] }
                            - { item: minecraft:leather }
                        death_loot: roseloot:cow
                        """.trimIndent(),
                ),
            )
        assertEquals(emptyList<Any>(), report.diagnostics)
        val cow = species(report, "cow")
        assertEquals(ItemRef("roseloot", "cow"), cow.deathLoot)
        assertEquals(
            listOf(
                DropSpec(ItemRef("minecraft", "beef"), 1..3, 0.8, setOf("player", "predator")),
                DropSpec(ItemRef("minecraft", "leather")),
            ),
            cow.drops.entries,
        )
        assertEquals(0.5, cow.drops.diseasedMult)
    }

    @Test
    @Tag("R-CFG-11")
    fun `without RoseLoot its table is off with a warning and the own drops stay`() {
        val report =
            load(
                mapOf(
                    "species/cow.yml" to
                        GROUND + "drops: { entries: [ { item: minecraft:beef } ] }\ndeath_loot: roseloot:cow\n",
                ),
                plugins = emptySet(),
            )
        val cow = species(report, "cow")
        assertNull(cow.deathLoot)
        assertEquals(1, cow.drops.entries.size)
        assertTrue(
            report.diagnostics.any { it.code == dev.roxandi.quill.core.DiagnosticCode.FEATURE_UNAVAILABLE },
            report.diagnostics.toString(),
        )
    }

    @Test
    @Tag("R-HLTH-05")
    fun `an amount of a drop is at least one item`() {
        val report =
            load(
                mapOf(
                    "species/cow.yml" to
                        GROUND + "drops: { entries: [ { item: minecraft:beef, amount: 0..2 } ] }\n",
                ),
            )
        assertTrue(report.failed)
        assertTrue(report.diagnostics.any { "drops.amount" in it.message }, report.diagnostics.toString())
    }

    @Test
    @Tag("R-SPC-01")
    @Tag("R-SPC-02")
    @Tag("R-SPC-03")
    fun `the example horse and chicken compile as recorded`() {
        val report = load(examples())
        GoldenFile.assertMatches("species-horse.txt", dump(species(report, "horse")))
        val dash = species(report, "horse").traits.getValue("dash")
        assertTrue(dash.active)
        assertEquals(30.0, dash.cost)
        assertEquals(400L, dash.cooldown)
        GoldenFile.assertMatches("species-chicken.txt", dump(species(report, "chicken")))
    }

    @Test
    fun `every example species compiles without a diagnostic and templates are not species`() {
        val report = load(examples())
        assertEquals(emptyList<Any>(), report.diagnostics)
        assertEquals(
            listOf("bee", "chicken", "drake", "duck", "horse"),
            report.snapshot
                ?.species
                ?.keys
                ?.map { it.path }
                ?.sorted(),
        )
    }

    @Test
    @Tag("R-SPC-02")
    @Tag("R-SPC-03")
    fun `a carrier body has a hitbox and every movement class is known`() {
        val files =
            MovementClass.entries.associate {
                val movement = it.name.lowercase()
                "species/$movement.yml" to
                    "body: { type: carrier, hitbox: { width: 1, height: 2.5 }, movement: $movement }"
            }
        val report = load(files)
        MovementClass.entries.forEach {
            val compiled = species(report, it.name.lowercase())
            assertEquals(it, compiled.movement)
            assertEquals(BodySpec.Carrier(1.0, 2.5), compiled.body)
        }
    }

    @Test
    @Tag("R-SPC-01")
    fun `a breed moves the mean of a gene, inline and in its own file`() {
        val report =
            load(
                mapOf(
                    "species/horse.yml" to
                        GROUND +
                        "genes: { speed: { min: 0.1, max: 0.3 }, lifespan: { min: 1d, max: 3d } }\n" +
                        "breeds: { arab: { name: Arab, controller: fast, genes: { speed: { mean: 0.25 } } } }",
                    "breeds/horse/arab.yml" to "genes: { lifespan: { mean: 2d } }",
                    "breeds/horse/shire.yml" to "id: horse/shire\nname: Shire",
                ),
            )
        val horse = species(report, "horse")
        assertEquals(mapOf("speed" to 0.25, "lifespan" to 2.0 * 24 * 60 * 60 * 20), horse.breeds["arab"]?.geneMeans)
        assertEquals("Arab", horse.breeds["arab"]?.name)
        assertEquals("fast", horse.breeds["arab"]?.controller)
        assertEquals("Shire", horse.breeds["shire"]?.name)
        assertEquals(GeneSpec.Range(0.1, 0.3, 0.0, false), horse.genes["speed"])
    }

    @Test
    @Tag("R-GEN-06")
    fun `a breed mean of a gene without sd is kept but warned about`() {
        val report =
            load(
                mapOf(
                    "species/horse.yml" to
                        GROUND +
                        "genes: { speed: { min: 0.1, max: 0.3, sd: 0.05 }, size: { min: 0.9, max: 1.1 } }\n" +
                        "breeds: { arab: { genes: { speed: { mean: 0.25 }, size: { mean: 1.0 } } } }",
                ),
            )
        val ignored = report.diagnostics.filter { it.code == DiagnosticCode.IGNORED_MEAN }
        assertEquals(1, ignored.size, ignored.toString())
        assertTrue("size" in ignored.single().message)
        assertEquals(mapOf("speed" to 0.25, "size" to 1.0), species(report, "horse").breeds["arab"]?.geneMeans)
    }

    @Test
    @Tag("R-LIFE-01")
    fun `a stage carries its duration, scale, rider and behavior templates`() {
        val text =
            """
            body: { type: CHICKEN, movement: ground }
            model:
              stages:
                egg: { item: minecraft:chicken_spawn_egg }
                baby: { model: chick, scale: 0.6, duration: 2d }
                adult: { model: chicken, duration: 40d, rideable: true }
                old: { model: chicken_old }
            stages:
              baby: { behavior: { add_templates: [young] } }
            """.trimIndent()
        val chicken = species(load(mapOf("species/chicken.yml" to text)), "chicken")
        assertEquals(listOf("egg", "baby", "adult", "old"), chicken.stages.map { it.name })
        assertEquals(listOf<Long?>(null, 2 * 1_728_000L, 40 * 1_728_000L, null), chicken.stages.map { it.duration })
        assertEquals(listOf(1.0, 0.6, 1.0, 1.0), chicken.stages.map { it.scale })
        assertEquals(listOf(false, false, true, false), chicken.stages.map { it.rideable == true })
        assertEquals(listOf("minecraft:chicken_spawn_egg", null, null, null), chicken.stages.map { it.item })
        assertEquals(listOf("young"), chicken.stages[1].behaviorTemplates)
        assertEquals(emptyList<String>(), chicken.stages[2].behaviorTemplates)
    }

    @Test
    @Tag("R-LIFE-01")
    fun `a stage section for a stage the species does not have is reported`() {
        val report =
            load(
                mapOf(
                    "species/chicken.yml" to
                        GROUND + "model: { stages: { adult: { model: chicken } } }\n" +
                        "stages: { baby: { behavior: { add_templates: [young] } } }",
                ),
            )
        assertTrue(report.failed, report.diagnostics.toString())
        assertTrue(report.diagnostics.any { "stages.baby is not a stage" in it.message }, report.diagnostics.toString())
    }

    @Test
    @Tag("R-LIFE-03")
    @Tag("R-LIFE-04")
    fun `growth and aging of a species compile`() {
        val report =
            load(
                mapOf(
                    "species/cow.yml" to GROUND + "growth: { feed_bonus: 10m, max_bonus_per_day: 1h }\n",
                    "species/sheep.yml" to GROUND + "aging: { productivity: 0.5, speed: 0.7, fertility: 0 }\n",
                    "species/goat.yml" to GROUND,
                ),
            )
        val cow = species(report, "cow")
        assertEquals(12_000L, cow.growth.feedBonus)
        assertEquals(72_000L, cow.growth.maxBonusPerDay)
        // Nothing set: feeding does not speed growth up and an old animal is not slower.
        assertEquals(GrowthSpec(), species(report, "goat").growth)
        assertEquals(AgingSpec(), species(report, "goat").aging)
        val sheep = species(report, "sheep")
        assertEquals(AgingSpec(productivity = 0.5, speed = 0.7, fertility = 0.0), sheep.aging)
        // A share below zero is not a multiplier.
        assertTrue(
            load(mapOf("species/cow.yml" to GROUND + "aging: { speed: -1 }")).diagnostics.any {
                "aging.speed" in it.message
            },
        )
    }

    @Test
    @Tag("R-LIFE-02")
    fun `a breed changes the look of a stage over the one of the species`() {
        val text =
            """
            body: { type: CHICKEN, movement: ground }
            genes: { yield: { min: 0.5, max: 1.5 } }
            model:
              stages:
                baby: { model: chick, item: minecraft:egg, scale: 0.6, duration: 2d }
                adult: { model: chicken, scale: 1.0 }
              animations: { peck: eat, fallback: { run: walk } }
            breeds:
              leghorn: { name: Leghorn }
              silkie:
                name: Silkie
                model:
                  stages:
                    adult: { model: silkie, scale: 0.9 }
                    baby: { model: silkie_chick }
                  animations: { peck: feather_peck }
            """.trimIndent()
        val chicken = species(load(mapOf("species/chicken.yml" to text)), "chicken")
        val silkie = chicken.breeds.getValue("silkie")
        assertEquals(
            mapOf(
                "adult" to StageAppearance("silkie", null, 0.9),
                "baby" to StageAppearance("silkie_chick", null, null),
            ),
            silkie.stages,
        )
        assertEquals(mapOf("peck" to "feather_peck"), silkie.animations)
        assertEquals(emptyMap<String, String>(), silkie.animationFallback)
        // A breed without a look keeps everything of the species.
        val leghorn = chicken.breeds.getValue("leghorn")
        assertEquals(emptyMap<String, StageAppearance>(), leghorn.stages)
        assertEquals(emptyMap<String, String>(), leghorn.animations)
    }

    @Test
    @Tag("R-LIFE-02")
    fun `a breed file may carry the look of the breed`() {
        val report =
            load(
                mapOf(
                    "species/chicken.yml" to GROUND + "model: { stages: { adult: { model: chicken } } }",
                    "breeds/chicken/silkie.yml" to "model: { stages: { adult: { model: silkie } } }",
                ),
            )
        val silkie = species(report, "chicken").breeds.getValue("silkie")
        assertEquals(StageAppearance("silkie"), silkie.stages.getValue("adult"))
    }

    @Test
    @Tag("R-LIFE-01")
    fun `a stage with a scale of zero fails the load`() {
        val report = load(mapOf("species/x.yml" to GROUND + "model: { stages: { adult: { model: m, scale: 0 } } }"))
        assertTrue(report.diagnostics.any { "a scale is a number greater than zero" in it.message })
        val breed =
            load(
                mapOf(
                    "species/x.yml" to GROUND + "model: { stages: { adult: { model: m } } }",
                    "breeds/x/a.yml" to "model: { stages: { adult: { scale: -1 } } }",
                ),
            )
        assertTrue(breed.diagnostics.any { "a scale is a number greater than zero" in it.message })
    }

    @Test
    @Tag("R-PERS-02")
    fun `a species sets the mean of a character axis`() {
        val report =
            load(
                mapOf(
                    "species/cow.yml" to GROUND + "personality: { bravery: 0.2, docility: 0.7 }",
                    "species/sheep.yml" to GROUND,
                ),
            )
        assertEquals(mapOf("bravery" to 0.2, "docility" to 0.7), species(report, "cow").personality)
        assertEquals(emptyMap<String, Double>(), species(report, "sheep").personality)
    }

    @Test
    @Tag("R-NEED-01")
    fun `the needs of a species compile with their speeds and thresholds`() {
        val report =
            load(
                mapOf(
                    "species/cow.yml" to
                        GROUND +
                        """
                        needs:
                          hunger: { decay: 4/h, low: 40, critical: 15 }
                          thirst: { decay: 1/30m }
                          comfort: {}
                          dragons:magic: { decay: 1/m }
                        """.trimIndent(),
                ),
            )
        val needs = species(report, "cow").needs
        assertEquals(4.0 / 72_000.0, checkNotNull(needs.getValue(NamespacedId.of("hunger")).decay), 1e-12)
        assertEquals(40.0, needs.getValue(NamespacedId.of("hunger")).low)
        assertEquals(15.0, needs.getValue(NamespacedId.of("hunger")).critical)
        assertEquals(1.0 / 36_000.0, checkNotNull(needs.getValue(NamespacedId.of("thirst")).decay), 1e-12)
        // A need without a speed takes the default of the module, and the default thresholds are 30 and 10.
        assertNull(needs.getValue(NamespacedId.of("comfort")).decay)
        assertEquals(30.0, needs.getValue(NamespacedId.of("comfort")).low)
        assertEquals(1.0 / 1_200.0, checkNotNull(needs.getValue(NamespacedId.of("dragons", "magic")).decay), 1e-12)
    }

    @Test
    @Tag("R-BRG-02")
    fun `the seasons of a need are read and ignored without RealisticSeasons`() {
        val text =
            GROUND +
                "needs:\n  hunger: { decay: 4/h, seasons: { winter: 1.5, summer: 0.8 } }\n"
        val with = load(mapOf("species/cow.yml" to text), plugins = setOf("RealisticSeasons"))
        assertEquals(
            mapOf("winter" to 1.5, "summer" to 0.8),
            species(with, "cow").needs.getValue(NamespacedId.of("hunger")).seasons,
        )
        // Without the plugin the species still loads; the field is off with MA-CFG-031.
        val without = load(mapOf("species/cow.yml" to text), plugins = emptySet())
        assertEquals(
            emptyMap<String, Double>(),
            species(without, "cow").needs.getValue(NamespacedId.of("hunger")).seasons,
        )
        assertEquals(listOf(DiagnosticCode.NO_SEASONS), without.diagnostics.map { it.code })
    }

    @Test
    @Tag("R-BRG-02")
    fun `a season is one of the four and its multiplier is not negative`() {
        val plugins = setOf("RealisticSeasons")
        val unknown =
            load(
                mapOf("species/cow.yml" to GROUND + "needs:\n  hunger: { seasons: { Wintr: 1.5 } }\n"),
                plugins = plugins,
            )
        assertTrue(unknown.failed, unknown.diagnostics.toString())
        val negative =
            load(
                mapOf("species/cow.yml" to GROUND + "needs:\n  hunger: { seasons: { winter: -1 } }\n"),
                plugins = plugins,
            )
        assertTrue(negative.failed, negative.diagnostics.toString())
    }

    @Test
    @Tag("R-PRD-01")
    fun `the diet and the favourite food of a need compile`() {
        val report =
            load(
                mapOf(
                    "species/cow.yml" to
                        GROUND +
                        "needs:\n  hunger: { decay: 3/h, diet: ['#grain', '#seeds'], favorite: minecraft:hay_block }\n",
                ),
            )
        val hunger = species(report, "cow").needs.getValue(NamespacedId.of("hunger"))
        assertEquals(listOf("grain", "seeds"), hunger.diet)
        assertEquals("minecraft:hay_block", hunger.favorite)
        // An item without a provider cannot be a favourite.
        val broken =
            load(mapOf("species/cow.yml" to GROUND + "needs:\n  hunger: { favorite: wheat }\n"))
        assertTrue(broken.failed, broken.diagnostics.toString())
    }

    @Test
    @Tag("R-NEED-08")
    fun `a broken need is reported`() {
        val broken =
            listOf(
                "hunger: { decay: fast }",
                "Hunger: { decay: 4/h }",
                "hunger: 5",
                "hunger: { decay: 4/h, low: 10, critical: 20 }",
            )
        broken.forEach { need ->
            val report = load(mapOf("species/cow.yml" to GROUND + "needs:\n  $need\n"))
            assertTrue(report.failed, need)
        }
        // A threshold outside 0…100 is a wrong value too.
        val report = load(mapOf("species/cow.yml" to GROUND + "needs:\n  hunger: { decay: 4/h, low: 170 }\n"))
        assertTrue(report.diagnostics.isNotEmpty())
    }

    @Test
    fun `a breed file without its species is reported and not read`() {
        val report = load(mapOf("breeds/yeti/white.yml" to "name: x", "breeds/lost.yml" to "name: x"))
        assertTrue(!report.failed)
        assertEquals(listOf("MA-CFG-003", "MA-CFG-003"), report.diagnostics.map { it.code.id })
    }

    @Test
    @Tag("R-SPC-01")
    fun `what a species cannot mean fails the load`() {
        val cases =
            listOf(
                "body: { type: UNICORN, movement: ground }",
                "body: { type: ARROW, movement: ground }",
                // Alive, but not a mob.
                "body: { type: ARMOR_STAND, movement: ground }",
                "body: { type: HORSE, movement: ground, remove_goals: [panik] }",
                "body: { type: HORSE, movement: ground, remove_goals: [Bad Goal] }",
                "body: { type: carrier, movement: ground }",
                "body: { type: HORSE, movement: crawling }",
                "name: no body",
                GROUND + "genes: { speed: { min: 2, max: 1 } }",
                GROUND + "genes: { speed: { min: 1 } }",
                GROUND + "genes: { speed: { max: 1 } }",
                GROUND + "genes: { speed: { min: 1, max: 2d } }",
                GROUND + "genes: { speed: { min: 1, max: 2, mutation: -1 } }",
                GROUND + "genes: { Speed: { min: 1, max: 2 } }",
                GROUND + "genes: { color: { alleles: [W, B], dominance: W } }",
                GROUND + "genes: { color: { alleles: [W, W], dominance: W > W } }",
                GROUND + "genes: { color: { alleles: [W] } }",
                GROUND + "genes: { color: { alleles: [W], dominance: W, min: 1 } }",
                GROUND + "genes: { speed: { min: 1, max: 2 } }\nbreeds: { a: { genes: { speed: { mean: 3 } } } }",
                GROUND + "breeds: { a: { genes: { speed: { mean: 1 } } } }",
                GROUND + "genes: { life: { min: 1d, max: 3d } }\nbreeds: { a: { genes: { life: { mean: 2 } } } }",
                GROUND +
                    "genes: { color: { alleles: [W, B], dominance: W > B } }\n" +
                    "breeds: { a: { genes: { color: { mean: 1 } } } }",
                GROUND + "breeds: [Bad Name]",
                GROUND + "modules: [Bad Module]",
                GROUND + "personality: { bravery: 2 }",
                GROUND + "personality: { bravery: very }",
            )
        cases.forEach { text ->
            val report = load(mapOf("species/x.yml" to text))
            assertTrue(report.failed, text)
            assertNull(report.snapshot, text)
        }
    }

    @Test
    @Tag("R-SPC-04")
    fun `a species replaces the goals that are taken away`() {
        val own = "body: { type: HORSE, movement: ground, remove_goals: [float, minecraft:panic, truffles:dig] }"
        val report = load(mapOf("species/x.yml" to own, "species/y.yml" to GROUND))
        assertEquals(
            listOf("minecraft:float", "minecraft:panic", "truffles:dig"),
            species(report, "x").removedGoals.map { it.value },
        )
        assertEquals(DEFAULT_REMOVED_GOALS, species(report, "y").removedGoals)
        // A misspelled default would silently stay on every body.
        assertEquals(emptySet<NamespacedId>(), DEFAULT_REMOVED_GOALS - VANILLA_GOALS)
    }

    @Test
    fun `module ids, tags, fallbacks and slots are read`() {
        val text =
            """
            body: { type: HORSE, movement: ground }
            modules: [needs, truffles:hunting]
            tags: ['#predator']
            model: { animations: { peck: eat, fallback: { run: walk } } }
            cosmetic_slots: { bows: { bones: [a, b], max: 3 }, head: { bone: c, order: 2 } }
            max_attached: 3000000000
            """.trimIndent()
        val compiled = species(load(mapOf("species/x.yml" to text)), "x")
        assertEquals(listOf("manimals:needs", "truffles:hunting"), compiled.modules.map { it.value })
        assertEquals(setOf("predator"), compiled.tags)
        assertEquals(mapOf("peck" to "eat"), compiled.animations)
        assertEquals(mapOf("run" to "walk"), compiled.animationFallback)
        assertEquals(listOf("a", "b"), compiled.cosmeticSlots.getValue("bows").bones)
        assertEquals(2, compiled.cosmeticSlots.getValue("head").order)
        assertEquals(Int.MAX_VALUE, compiled.maxAttached)
    }

    @Test
    @Tag("R-SKIN-01")
    fun `skins are read with their stages, cosmetics and chance`() {
        val text =
            """
            body: { type: HORSE, movement: ground }
            skins:
              default: by_breed
              owner_bound: true
              available:
                black:
                  name: Black
                  stages: { adult: { model: horse_black, scale: 1.1 }, baby: { textures: foal_black } }
                  cosmetics:
                    saddle: { mode: part, part: saddle/black }
                    bow: ~
              rare:
                black: { chance: 0.05 }
                cremello: { gene: color=cc }
                odd: { chance: 7 }
            """.trimIndent()
        val spec = species(load(mapOf("species/x.yml" to text)), "x")
        assertEquals("by_breed", spec.defaultSkin)
        assertEquals(true, spec.ownerBound)
        val skins = spec.skins
        val black = skins.getValue("black")
        assertEquals("foal_black", black.stages.getValue("baby").textures)
        assertEquals("Black", black.name)
        assertEquals(0.05, black.rarity)
        assertEquals("horse_black", black.stages.getValue("adult").model)
        assertEquals(CosmeticRender.Part("saddle/black"), black.cosmetics["saddle"])
        assertEquals(CompiledSkin("cremello", rarity = 1.0, gene = "color=cc"), skins.getValue("cremello"))
        assertEquals(1.0, skins.getValue("odd").rarity)
        val listed =
            species(
                load(
                    mapOf("species/y.yml" to "body: { type: HORSE, movement: ground }\nskins: { available: [a, b] }"),
                ),
                "y",
            )
        assertEquals(listOf("a", "b"), listed.skins.keys.toList())
    }

    @Test
    @Tag("R-RIDE-03")
    fun `riding is read with its gaits, requirements and controllers`() {
        val text =
            """
            body: { type: HORSE, movement: ground }
            riding:
              controllers: { ground: ground, harness: harness }
              flight: { max_height: 170, stamina_drain: 4/s, glide: false, dive: false }
              input: { gallop: SPRINT }
              gaits: { walk: 0.3, gallop: 1.2 }
              requires: saddle
              min_trust: 60
              seats: [seat#rider]
            """.trimIndent()
        val riding = checkNotNull(species(load(mapOf("species/x.yml" to text)), "x").riding)
        assertEquals(setOf("saddle"), riding.requires)
        assertEquals(mapOf("walk" to 0.3, "trot" to 0.7, "gallop" to 1.2), riding.gaits)
        assertEquals(mapOf("gallop" to "SPRINT"), riding.input)
        assertEquals(mapOf("ground" to "ground", "harness" to "harness"), riding.controllers)
        assertEquals(60.0, riding.minTrust)
        assertEquals(
            dev.roxandi.manimals.api
                .FlightSpec(170, 0.2, false, false),
            riding.flight,
        )
        val list = "body: { type: HORSE, movement: ground }\nriding: { requires: [saddle, bridle] }"
        val plain = checkNotNull(species(load(mapOf("species/y.yml" to list)), "y").riding)
        assertEquals(setOf("saddle", "bridle"), plain.requires)
        val invalid = GROUND + "riding: { flight: { stamina_drain: -4/s } }"
        assertTrue(load(mapOf("species/y.yml" to invalid)).failed)
        assertEquals(RidingSpec.DEFAULT_GAITS, plain.gaits)
        assertEquals(RidingSpec.DEFAULT_MIN_TRUST, plain.minTrust)
        assertNull(species(load(mapOf("species/z.yml" to "body: { type: HORSE, movement: ground }")), "z").riding)
    }
}
