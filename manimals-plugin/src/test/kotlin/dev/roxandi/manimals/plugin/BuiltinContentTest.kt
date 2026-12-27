package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PopulationReason
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.core.content.CoreSnapshot
import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.GoldenFile
import dev.roxandi.manimals.testkit.SimWorld
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import java.io.File
import java.util.jar.JarFile

internal fun installExamples(folder: File) {
    val species = folder.resolve("species").apply { mkdirs() }
    Fixtures.all().forEach { (path, text) ->
        if (path.startsWith("optional/species/")) species.resolve(path.substringAfterLast('/')).writeText(text)
    }
}

/** The content that ships in the jar: it loads without a diagnostic, and its species behave as the scenarios say. */
class BuiltinContentTest {
    @Test
    @Tag("validateContent")
    fun `validation identifies missing translations in partial server replacements without editing them`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val commands = MaCommands(plugin.core, plugin.server)
            val languages = plugin.dataFolder.resolve("lang").apply { mkdirs() }
            val custom = "# keep my changes\ncommand: {denied: Custom denial}\n"
            val overrides = listOf("en.yml", "ru.yml").map { languages.resolve(it).apply { writeText(custom) } }
            val revision = plugin.core.revision
            val lines = commands.handle(plugin.server.consoleSender, "validate")
            for (file in overrides) {
                val prefix = "lang/${file.name}: missing keys: "
                val missing = lines.filter { it.startsWith(prefix) }.flatMap { it.removePrefix(prefix).split(", ") }
                val defaults = plugin.core.localization.keys(file.nameWithoutExtension)
                assertEquals(defaults - "command.denied", missing.toSet())
                assertTrue("pets.empty" in missing)
                assertTrue(lines.any { "content/lang/${file.name}" in it && "merge" in it })
                assertEquals(custom, file.readText())
            }
            assertEquals(revision, plugin.core.revision)
            val published = checkNotNull(plugin.core.reload().snapshot)
            val texts = Localization.of(published.files)
            assertEquals(setOf("command.denied"), texts.keys("en"))
            assertEquals(texts.keys("en"), texts.keys("ru"))
            assertEquals(texts.keys("en"), plugin.core.localization.keys("en"))
            val migrated = custom.replace("command:", "config-version: 1\ncommand:")
            overrides.forEach { assertEquals(migrated, it.readText()) }
            val active = commands.handle(plugin.server.consoleSender, "validate")
            for (file in overrides) {
                assertTrue(active.any { "lang/${file.name}: missing keys" in it && "pets.empty" in it })
                assertTrue(active.any { "content/lang/${file.name}" in it && "merge" in it })
                assertEquals(migrated, file.readText())
            }
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    @Tag("validateContent")
    fun `production languages load alongside the jar content and translate every population reason`() {
        withContent(includeExamples = false) { snapshot ->
            val languages = Localization.of(snapshot.files)
            assertEquals(setOf("en", "ru"), languages.ids)
            assertEquals(languages.keys("en"), languages.keys("ru"))
            PopulationReason.entries.forEach {
                assertTrue("command.population.${it.name}" in languages.keys("en"), it.name)
            }
            JarFile(System.getProperty("plugin.jar")).use { jar ->
                val paths =
                    jar
                        .entries()
                        .asSequence()
                        .map { it.name }
                        .filter { it.startsWith("content/") && it.endsWith(".yml") && it != "content/curves.yml" }
                        .map { it.removePrefix("content/").removeSuffix(".yml") }
                        .toSet()
                assertEquals(paths, snapshot.files.keys)
                val manifest = jar.getInputStream(jar.getJarEntry("paper-plugin.yml")).bufferedReader().readText()
                for (sub in listOf("doctor", "profile", "population", "explain")) {
                    assertTrue("      manimals.admin.$sub: true" in manifest)
                    assertTrue("\n  manimals.admin.$sub:" in manifest)
                }
            }
        }
    }

    @Test
    @Tag("validateContent")
    fun `starter reacts to affection and play and pigeons share alarm then return to their roost`() {
        withContent(includeExamples = false) { snapshot ->
            val world = SimWorld(seed = 5)
            val cat = world.add("cat", behavior(snapshot, "cat"), animalValues())
            val pigeon = world.add("bird", behavior(snapshot, "pigeon"), animalValues())

            fun fire(
                id: String,
                event: String,
                name: String,
            ) = world.tick(mapOf(id to listOf(BehaviorEvent(event, mapOf("name" to name)))))
            fire("cat", "command", "pet")
            assertEquals("activity/purr", cat.runtime.activePath("activity"))
            fire("cat", "command", "play")
            assertEquals("activity/play", cat.runtime.activePath("activity"))
            world.tick(mapOf("bird" to listOf(BehaviorEvent("player_near", mapOf("r" to 3.0)))))
            assertEquals("activity/alarm", pigeon.runtime.activePath("activity"))
            val profile = checkNotNull(snapshot.species.getValue(NamespacedId.of("pigeon")).profile)
            assertEquals("alert", profile.roles["ground.alert"])
            assertEquals("blink", profile.layers["blink"]?.clip)
            val markers = profile.markers
            assertEquals(6, markers.getValue("peck").single().tick)
            assertEquals(4, markers.getValue("launch").single().tick)
            world.ticks(2)
            assertEquals("activity/alarm", pigeon.runtime.activePath("activity"))
            world.ticks(2)
            assertEquals("activity/launch", pigeon.runtime.activePath("activity"))
            fire("bird", "marker", "liftoff")
            assertEquals("activity/flee", pigeon.runtime.activePath("activity"))
            world.ticks(61)
            assertEquals("activity/return", pigeon.runtime.activePath("activity"))
            fire("bird", "signal", "depart")
            assertEquals("activity/launch", pigeon.runtime.activePath("activity"))
        }
    }

    @Test
    @Tag("R-RIDE-09")
    fun `S-12 panic checks the rider once and a dismount ends the ride`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 6)
            val horse = world.add("horse", behavior(snapshot, "horse"), animalValues() + ("ridden" to true))
            world.tick(mapOf("horse" to listOf(BehaviorEvent("mount"))))
            assertEquals("activity/ridden", horse.runtime.activePath("activity"))
            assertTrue(horse.runtime.goto("mood", "panic"))
            world.ticks(3)
            assertEquals("activity/buck", horse.runtime.activePath("activity"))
            horse.values["ridden"] = false
            world.tick(mapOf("horse" to listOf(BehaviorEvent("dismount"))))
            // Idle can immediately select another activity on this same tick.
            assertTrue(horse.runtime.activePath("activity") !in setOf("activity/ridden", "activity/buck"))
            assertEquals(1, world.journal.count { it.endsWith("-> activity/buck") })
        }
    }

    private val species = listOf("cat", "pigeon")
    private val examples = listOf("chicken", "cow", "dog", "drake", "duck", "goat", "horse", "sheep")

    @Test
    @Tag("R-RIDE-03")
    fun `a newly broken adult can ride with the example settings`() {
        withContent { snapshot ->
            for (name in listOf("drake", "horse")) {
                val mount = snapshot.species.getValue(NamespacedId.of(name))
                assertTrue("breaking" in mount.taming, name)
                val riding = checkNotNull(mount.riding)
                assertTrue(riding.minTrust in 0.1..10.0, name)
                assertTrue(riding.requires.isEmpty(), name)
                assertTrue(mount.stages.single { it.name == "adult" }.rideable != false, name)
            }
        }
    }

    @Test
    fun `working dogs switch from gathering to guarding and can stand down`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 7)
            val dog = world.add("dog", behavior(snapshot, "dog"), animalValues())
            for ((command, state) in mapOf("follow" to "gather", "guard" to "watch", "stay" to "stay")) {
                world.tick(mapOf("dog" to listOf(BehaviorEvent("command", mapOf("name" to command)))))
                world.ticks(2)
                assertEquals("activity/$state", dog.runtime.activePath("activity"))
            }
        }
    }

    @Test
    fun `a startled pigeon lifts on the wing beat or on timeout without a model`() {
        withContent(includeExamples = false) { snapshot ->
            val bird = snapshot.species.getValue(NamespacedId.of("pigeon"))
            assertEquals(setOf("rock", "fantail"), bird.breeds.keys)
            val beat = checkNotNull(bird.profile).markers.getValue("launch").single()
            val world = SimWorld(seed = 15)
            val flock =
                listOf(
                    "gray",
                    "white",
                ).associateWith { world.add(it, behavior(snapshot, "pigeon"), animalValues()) }
            world.tick(flock.mapValues { listOf(BehaviorEvent("damaged")) })
            assertEquals("activity/launch", flock.getValue("gray").runtime.activePath("activity"))
            world.tick(mapOf("gray" to listOf(BehaviorEvent("marker", mapOf("name" to beat.event)))))
            assertEquals("activity/flee", flock.getValue("gray").runtime.activePath("activity"))
            world.ticks(12)
            assertEquals("activity/flee", flock.getValue("white").runtime.activePath("activity"))
        }
    }

    @Test
    fun `a pet cat follows commands and flees danger even when told to sit`() {
        withContent(includeExamples = false) { snapshot ->
            val world = SimWorld(seed = 3)
            val cat = world.add("cat", behavior(snapshot, "cat"), animalValues())
            world.tick(mapOf("cat" to listOf(BehaviorEvent("command", mapOf("name" to "sit")))))
            assertEquals("activity/sit", cat.runtime.activePath("activity"), world.text())
            world.tick(mapOf("cat" to listOf(BehaviorEvent("damaged"))))
            assertEquals("activity/flee", cat.runtime.activePath("activity"), world.text())
        }
    }

    private fun withContent(
        includeExamples: Boolean = true,
        body: (CoreSnapshot) -> Unit,
    ) {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            if (includeExamples) {
                installExamples(plugin.dataFolder)
                plugin.core.reload()
            }
            body(plugin.core.snapshot() ?: error("the content did not load"))
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    @Tag("validateContent")
    fun `the optional square compiles with the shipped pigeon and stays opt in`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val populations = plugin.core.populations()
            assertTrue(populations.list().isEmpty())
            val examples = Fixtures.all()
            for (file in listOf("profiles/ambient.yml", "populations/city_square.yml")) {
                val destination = plugin.dataFolder.resolve(file)
                destination.parentFile.mkdirs()
                destination.writeText(examples.getValue("optional/$file"))
            }
            val report = plugin.core.reload()
            assertTrue(!report.failed, report.diagnostics.toString())
            val square = populations.list().single()
            assertEquals("manimals:pigeon", square.species)
            assertEquals(12, square.target)
            assertEquals(18, square.maximum)
            assertEquals(80, square.worldMaximum)
            assertEquals(80, square.worldModelMaximum)
            val sender = plugin.server.consoleSender
            val commands = MaCommands(plugin.core, plugin.server)
            val revision = plugin.core.revision
            val before = populations.metrics()
            val validation = commands.handle(sender, "validate --profile companion")
            assertTrue(validation.any { "manimals:cat" in it && "follow" in it && "unhandled=[]" in it })
            assertTrue(validation.any { "manimals:pigeon" in it && "unhandled=[follow" in it })
            assertTrue(validation.any { "model_readiness" in it && "pigeon_rock" in it && "BACKEND_UNAVAILABLE" in it })
            assertEquals(listOf("city_square"), commands.suggest(sender, "population preview cit"))
            assertTrue(commands.handle(sender, "population list").any { "city_square" in it })
            assertTrue(commands.handle(sender, "population inspect city_square").any { "12" in it && "18" in it })
            val lines = commands.handle(sender, "population preview city_square")
            assertTrue(lines.any { "NO_WORLD" in it && "world" in it }, lines.toString())
            assertTrue(lines.any { "BACKEND_UNAVAILABLE" in it }, lines.toString())
            assertTrue(commands.handle(sender, "population preview nowhere").any { "UNKNOWN_AREA" in it })
            assertEquals(revision, plugin.core.revision)
            assertEquals(before.pending, populations.metrics().pending)
            assertEquals(before.admitted, populations.metrics().admitted)
            assertEquals(0, populations.inspect("city_square")?.reserved)
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    @Tag("validateContent")
    fun `the built-in species load without a diagnostic`() {
        withContent(includeExamples = false) { snapshot ->
            val found = snapshot.diagnostics.map { "${it.code.id} ${it.pos.file}: ${it.message}" }
            assertEquals(emptyList<String>(), found)
            assertEquals(species.map { NamespacedId.of(it) }.toSet(), snapshot.species.keys)
            assertEquals(species.map { NamespacedId.of(it) }.toSet(), snapshot.behaviors.keys)
            assertTrue("grain" in snapshot.tags.items, snapshot.tags.items.toString())
            assertTrue("predator" in snapshot.tags.entities, snapshot.tags.entities.toString())
        }
    }

    @Test
    @Tag("R-HERD-02")
    fun `a hungry predator stalks its prey and then dashes`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val dir = plugin.dataFolder.resolve("species").also { it.mkdirs() }
            dir.resolve("hunter.yml").writeText(
                """
                extends: [predator]
                body: {type: WOLF}
                predator_of: [chicken]
                """.trimIndent(),
            )
            plugin.core.reload()
            val snapshot = checkNotNull(plugin.core.snapshot())
            val hunter = snapshot.species.getValue(NamespacedId.of("hunter"))
            assertEquals(setOf(NamespacedId.of("chicken")), hunter.predatorOf)
            val world = SimWorld(seed = 6)
            val values = animalValues() + mapOf("need(hunger)" to 0.9, "near(#prey, 16.0)" to true)
            val wolf = world.add("wolf", behavior(snapshot, "hunter"), values)
            world.tick()
            assertEquals("activity/stalk", wolf.runtime.activePath("activity"), world.text())
            world.ticks(40)
            assertEquals("activity/dash", wolf.runtime.activePath("activity"), world.text())
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    @Tag("validateContent")
    fun `the sick template and disease configuration can be enabled on a species`() {
        MockBukkit.mock()
        try {
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val dir = plugin.dataFolder.resolve("species").also { it.mkdirs() }
            dir.resolve("sick_test.yml").writeText(
                """
                body: {type: HORSE, movement: ground}
                behavior: {extends: [base/animal, sick]}
                genes: {lifespan: {min: 30gd, max: 60gd}}
                aging: {death_window: 2gd}
                diseases:
                  hoof_rot:
                    daily_risk: 0.02
                    immunity: 0.25
                    immunity_penalty: 1
                    risk: {crowd_radius: 5, crowd_limit: 4, crowding: 2, dirty_above: 0.5, dirt: 3}
                    contagion: {interval: 20s, radius: 4, chance: 0.15}
                    symptoms: {interval: 5m, damage: 1}
                    cure: {item: "minecraft:honey_bottle", chance: 0.5, vet_mult: 2}
                """.trimIndent(),
            )
            plugin.core.reload()
            val snapshot = checkNotNull(plugin.core.snapshot())
            val id = NamespacedId.of("sick_test")
            val spec = checkNotNull(snapshot.species[id])
            assertEquals(48_000L, spec.aging.deathWindow)
            assertEquals(
                2.0,
                spec.diseases
                    .getValue("hoof_rot")
                    .cure
                    ?.vetMultiplier,
            )
            assertTrue("activity/sick/limp" in snapshot.behaviors.getValue(id).states)
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    @Tag("validateContent")
    fun `the default and optional species compile together and match their golden files`() {
        withContent { snapshot ->
            assertTrue(snapshot.diagnostics.isEmpty(), snapshot.diagnostics.toString())
            (species + examples).forEach { id ->
                val lines = mutableListOf<String>()
                render("species/$id", snapshot.files.getValue("species/$id"), "", lines)
                GoldenFile.assertMatches("species-$id.txt", lines.joinToString("\n", postfix = "\n"))
            }
        }
    }

    @Test
    @Tag("R-BHV-05")
    fun `S-01 a built-in cow stands, lies down to chew, dozes and stands up`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 6)
            world.add("cow", behavior(snapshot, "cow"), animalValues())
            repeat(12_000) { world.tick() }
            // It lies down to chew, dozes, and stands up after the rest of 2m..4m (R-BHV-05, S-01).
            val wanted =
                listOf(
                    "cow activity: activity/graze -> activity/rest/chew",
                    "cow activity: activity/rest/chew -> activity/rest/doze",
                    "cow posture: posture/lie -> posture/stand",
                )
            assertTrue(isSubsequence(wanted, world.journal), world.text())
            GoldenFile.assertMatches("scenario-s01.txt", world.text())
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `the wander state of a built-in animal has the wander goal, or the animal never moves`() {
        withContent { snapshot ->
            val wander = behavior(snapshot, "cow").states["activity/wander"]
            assertEquals("wander", wander?.goal?.name)
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `a cow told to idle and then resting starts its rest from chewing, not from the doze it left`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 5)
            world.add("cow", behavior(snapshot, "cow"), animalValues())
            val cow = world.animal("cow")
            repeat(20_000) {
                if (cow.runtime.activePath("activity") == "activity/rest/doze") return@repeat
                world.tick()
            }
            assertTrue(cow.runtime.activePath("activity") == "activity/rest/doze", "the cow must doze first")
            cow.runtime.goto("activity", "idle")
            var rested: String? = null
            repeat(20_000) {
                if (rested == null) {
                    world.tick()
                    rested = cow.runtime.activePath("activity")?.takeIf { it.startsWith("activity/rest") }
                }
            }
            assertEquals("activity/rest/chew", rested)
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `a lone cow with no needs grazes, walks and rests in turn, and resting is not most of its time`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 11)
            world.add("cow", behavior(snapshot, "cow"), animalValues())
            var grazing = 0
            var walking = 0
            var resting = 0
            repeat(36_000) {
                world.tick()
                val path =
                    world
                        .animal("cow")
                        .runtime
                        .activePath("activity")
                        .orEmpty()
                when {
                    path == "activity/graze" -> grazing++
                    path == "activity/wander" -> walking++
                    path.startsWith("activity/rest") -> resting++
                }
            }
            assertTrue(grazing > 0 && walking > 0 && resting > 0, "graze $grazing, wander $walking, rest $resting")
            assertTrue(resting < 18_000, "rest $resting of 36000 ticks")
        }
    }

    @Test
    @Tag("R-BHV-05")
    fun `S-02 a hit makes a chewing horse flee in fear and it chews again after the flight`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 6)
            world.add("horse", behavior(snapshot, "horse"), animalValues())
            var waited = 0
            while (world.animal("horse").runtime.activePath("activity") != "activity/rest/chew" && waited++ < 6000) {
                world.tick()
            }
            assertEquals("activity/rest/chew", world.animal("horse").runtime.activePath("activity"), world.text())

            // The fear of the trigger is an emotion; the mood region follows it in the core, not in this simulation.
            world.tick(mapOf("horse" to listOf(BehaviorEvent("damaged"))))
            assertEquals("activity/flee", world.animal("horse").runtime.activePath("activity"))

            world.ticks(200)
            assertEquals("activity/rest/chew", world.animal("horse").runtime.activePath("activity"), world.text())
            GoldenFile.assertMatches("scenario-s02.txt", world.text())
        }
    }

    @Test
    @Tag("R-PRD-03")
    fun `the farm species give their products from the species file`() {
        withContent { snapshot ->
            fun products(id: String) = snapshot.species.getValue(NamespacedId.of(id)).products

            // A game day is 20 real minutes (R-TIME-01): a hen lays one egg in a nest a day.
            val egg = products("chicken").getValue("egg")
            assertEquals("nest", egg.station)
            assertEquals(24_000L, egg.every)
            assertEquals(products("chicken").getValue("egg").item, products("duck").getValue("egg").item)
            listOf("cow", "goat").forEach { id ->
                val milk = products(id).getValue("milk")
                assertEquals("minecraft:bucket", milk.tool)
                assertTrue(milk.consumeTool)
                assertTrue(milk.cooldown > 0)
            }
            val wool = products("sheep").getValue("wool")
            assertEquals("minecraft:shears", wool.tool)
            assertEquals(1..3, wool.amount)
            assertEquals(emptyMap<String, Any>(), products("horse"))
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `a farm bird sits in a nest once it got there and gives the nest up when there is none`() {
        withContent { snapshot ->
            fun hen(): Pair<SimWorld, SimWorld.SimAnimal> {
                val world = SimWorld(seed = 3)
                world.add("hen", behavior(snapshot, "chicken"), animalValues())
                val hen = world.animal("hen")
                hen.runtime.goto("activity", "brood")
                world.tick()
                assertEquals("activity/brood/to_nest", hen.runtime.activePath("activity"))
                return world to hen
            }
            val (arrived, sitting) = hen()
            arrived.tick(mapOf("hen" to listOf(BehaviorEvent("goal_done"))))
            assertEquals("activity/brood/sit", sitting.runtime.activePath("activity"))

            val (refused, given) = hen()
            refused.tick(mapOf("hen" to listOf(BehaviorEvent("goal_failed"))))
            // It left the nest for whatever it chose next: the idle choice runs in the same tick.
            assertTrue(given.runtime.activePath("activity")?.startsWith("activity/brood") == false)
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `a farm bird roosts at night, and sleeps on the ground without a coop`() {
        withContent { snapshot ->
            val world = SimWorld(seed = 3)
            world.add(
                "hen",
                behavior(snapshot, "chicken"),
                animalValues() + mapOf("night" to true, "need(energy)" to 0.8),
            )
            val hen = world.animal("hen")
            var waited = 0
            while (hen.runtime.activePath("activity")?.startsWith("activity/roost") != true && waited++ < 6000) {
                world.tick()
            }
            assertEquals("activity/roost/to_roost", hen.runtime.activePath("activity"), world.text())
            world.tick(mapOf("hen" to listOf(BehaviorEvent("goal_done"))))
            assertEquals("activity/roost/perch", hen.runtime.activePath("activity"))

            val lone = SimWorld(seed = 3)
            lone.add("hen", behavior(snapshot, "chicken"), animalValues())
            val ground = lone.animal("hen")
            ground.runtime.goto("activity", "roost")
            lone.tick()
            lone.tick(mapOf("hen" to listOf(BehaviorEvent("goal_failed"))))
            assertEquals("activity/sleep", ground.runtime.activePath("activity"))
        }
    }

    @Test
    @Tag("R-BHV-12")
    fun `a farm bird takes a dust bath on bare ground and not on grass`() {
        withContent { snapshot ->
            fun bathes(ground: String): Boolean {
                val world = SimWorld(seed = 9)
                world.add("hen", behavior(snapshot, "chicken"), animalValues() + ("block_below" to ground))
                repeat(36_000) { world.tick() }
                return world.journal.any { it.endsWith("-> activity/dust_bath") }
            }
            assertTrue(bathes("dirt"))
            assertTrue(!bathes("stone"))
        }
    }

    private fun behavior(
        snapshot: CoreSnapshot,
        id: String,
    ) = snapshot.behaviors[NamespacedId.of(id)] ?: error("no behavior of $id")

    private fun animalValues(): Map<String, Any?> =
        mapOf(
            "need(hunger)" to 0.0,
            "need(thirst)" to 0.0,
            "need(energy)" to 0.3,
            "night" to false,
            "sheltered" to true,
            "ridden" to false,
            "bravery" to 0.4,
            "curiosity" to 0.5,
            "sociability" to 0.8,
            "block_below" to "grass_block",
        )

    private fun isSubsequence(
        wanted: List<String>,
        lines: List<String>,
    ): Boolean {
        val rest = lines.iterator()
        return wanted.all { step -> rest.asSequence().any { it.endsWith(step) } }
    }

    private fun render(
        key: String,
        node: RawNode,
        indent: String,
        out: MutableList<String>,
    ) {
        when (node) {
            is ScalarNode -> {
                out += "$indent$key: ${node.value}"
            }

            is ListNode -> {
                out += "$indent$key:"
                node.items.forEach { render("-", it, "$indent  ", out) }
            }

            is MapNode -> {
                out += "$indent$key:"
                node.entries.forEach { (name, entry) -> render(name, entry.value, "$indent  ", out) }
            }
        }
    }
}
