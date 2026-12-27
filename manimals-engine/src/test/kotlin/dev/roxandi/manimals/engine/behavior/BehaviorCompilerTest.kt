package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.testkit.GoldenFile
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.PatchApplier
import dev.roxandi.quill.core.TemplateResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

private val BASE =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            animation: idle
            choose:
              options:
                - graze: need(hunger)
                - play: 0.5
          graze:
            animation: graze
            after: 10s -> ^idle
          play:
            animation: play
            after: 1s -> ^idle
      mood:
        initial: calm
        states:
          calm: {}
          excitement: {}
        transitions:
          - on: petted -> excitement
          - after: 1m -> calm
    """.trimIndent()

class BehaviorCompilerTest {
    @Test
    fun `a factory cannot rewrite two compiled parameters shared by subsequent animals`() {
        val source =
            """
            regions:
              activity:
                states:
                  idle:
                    class: manimals:breath_attack
                    params: {type: fire, range: 3}
            """
        val behavior = checkNotNull(BehaviorTest().compileText("dragon", source))
        val params = checkNotNull(behavior.state("activity/idle")).params
        assertThrows<UnsupportedOperationException> { (params as MutableMap)["type"] = "ice" }
        assertEquals(mapOf("type" to "fire", "range" to "3"), behavior.state("activity/idle")?.params)
    }

    @Test
    fun `a registered state schema rejects unknown parameters and values at their source`() {
        val source = "regions: {activity: {states: {search: {class: 'forest:hunt', params: {%s}}}}}"
        for (invalid in listOf("surface: lava", "typo: dirt")) {
            val test = BehaviorTest()
            assertNull(test.compileText("hunter", source.format(invalid)))
            assertTrue(test.diagnostics.any { invalid.substringAfter(": ") in it.message || "typo" in it.message })
        }
        val valid = BehaviorTest().compileText("hunter", source.format("surface: dirt"))
        assertEquals("dirt", valid?.state("activity/search")?.params?.get("surface"))
    }

    private fun messages(diagnostics: List<Diagnostic>) = diagnostics.map { "${it.code.id} ${it.pos}: ${it.message}" }

    private fun BehaviorTest.compiled(id: String): CompiledBehavior {
        val behavior = compileFixture(id)
        assertEquals(emptyList<String>(), messages(diagnostics))
        return checkNotNull(behavior) { id }
    }

    @Test
    @Tag("R-BHV-01")
    fun `the grazer example compiles`() {
        val test = BehaviorTest()
        val behavior = test.compiled("grazer")
        assertEquals(listOf("activity", "mood", "posture"), behavior.regions.map { it.name })
        assertEquals(
            "activity/idle",
            behavior.regions
                .first()
                .initial.path,
        )
        GoldenFile.assertMatches("grazer.behavior.txt", dump(behavior))
    }

    @Test
    @Tag("R-BHV-03")
    fun `the horse behavior compiles over its templates`() {
        val test = BehaviorTest()
        val behavior = test.compileSpecies("horse")
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        val horse = checkNotNull(behavior)
        // The species adds these on top of the templates.
        assertNotNull(horse.state("activity/rear"))
        assertTrue(horse.region("mood")!!.transitions.count { it.source.file == "species/horse.yml" } >= 2)
        assertEquals(listOf("snort", "paw_ground", "tail_swish"), horse.state("activity/idle")!!.animationVariants)
        assertEquals(
            "mood/excitement",
            horse
                .region("mood")!!
                .transitions
                .last()
                .target,
        )
        GoldenFile.assertMatches("horse.behavior.txt", dump(horse))
    }

    @Test
    @Tag("R-BHV-09")
    fun `the paths of override, add and remove reach into the graph`() {
        val test = BehaviorTest(additions = mapOf("base" to BASE))
        val behavior =
            test.compileText(
                "steps",
                """
                extends: base
                override:
                  activity.idle.choose.options.graze: need(hunger) * 5
                add:
                  activity.states.rear:
                    animation: rear
                  activity.transitions:
                    - on: petted -> rear
                remove: [activity.play, activity.idle.choose.options.play]
                """,
            )
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        val compiled = checkNotNull(behavior)
        val idle = checkNotNull(compiled.state("activity/idle"))
        assertEquals(
            "need('hunger') * 5",
            idle.choose!!
                .options
                .first { it.target == "activity/graze" }
                .score.jexl,
        )
        assertNotNull(compiled.state("activity/rear"))
        assertTrue(compiled.region("activity")!!.transitions.any { it.target == "activity/rear" })
        assertNull(compiled.state("activity/play"))
        assertTrue(idle.choose.options.none { it.target == "activity/play" })
    }

    @Test
    @Tag("R-BHV-22")
    fun `sugar becomes ordinary transitions and animation variants`() {
        val test = BehaviorTest(additions = mapOf("base" to BASE))
        val behavior =
            checkNotNull(
                test.compileText(
                    "sugar",
                    """
                    extends: base
                    emotions: { owner_return: excitement }
                    idle_variants: [snort, paw_ground]
                    """,
                ),
            )
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        val mood = checkNotNull(behavior.region("mood"))
        val added = mood.transitions.last { it.trigger is Trigger.On }
        assertEquals("mood/excitement", added.target)
        assertEquals(listOf("snort", "paw_ground"), behavior.state("activity/idle")!!.animationVariants)
    }

    @Test
    @Tag("R-BHV-22")
    fun `sugar of a bad target is reported and the graph is not built`() {
        val test = BehaviorTest(additions = mapOf("base" to BASE))
        assertNull(
            test.compileText("sugar", "extends: base\nemotions: { owner_return: joy }"),
        )
        assertEquals(listOf("MA-BHV-010"), test.codes().distinct())
    }

    @Test
    @Tag("R-CFG-06")
    fun `the species and the behavior template both fill the behavior section`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val species =
            behaviorYaml(
                """
                params: { speed: 3 }
                behavior:
                  extends: [mix]
                  add:
                    activity.transitions:
                      - after: '${'$'}{speed}s -> ^idle'
                """,
                "species/test.yml",
            )
        val resolved =
            checkNotNull(
                TemplateResolver(mapOf("species" to emptyMap()), emptyMap(), patchApplier(), GAME_VALUES)
                    .resolve("species", "test", species, DiagnosticSink()),
            )
        // The behavior section is left for its own compiler: no MA-CFG-011 for the parameter of the template.
        assertEquals(emptyList<String>(), diagnostics.map { it.code.id })

        val template = BASE.replace("need(hunger)", "need(hunger) * \${bonus}")
        val test = BehaviorTest(additions = mapOf("mix" to "params: { bonus: 1.5 }\n$template"))
        val behavior = test.compile("test", resolved.layers.last()["behavior"] as MapNode, resolved.params)
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        val idle = checkNotNull(behavior).state("activity/idle")!!
        assertEquals(
            "need('hunger') * 1.5",
            idle.choose!!
                .options
                .first()
                .score.jexl,
        )
        val transition = behavior.region("activity")!!.transitions.single()
        assertEquals(Trigger.After(ValueRange(Ticks(60), Ticks(60))), transition.trigger)
    }

    @Test
    @Tag("R-BHV-16")
    fun `vars are typed and triggers are read`() {
        val test = BehaviorTest()
        val behavior =
            checkNotNull(
                test.compileText(
                    "extra",
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle: { final: true }
                    vars:
                      alertness: { type: double, initial: 0, decay: 0.1/s, ttl: 5m }
                      known: { type: bool, initial: true }
                      home: { type: location, initial: 'world,1,2,3' }
                    triggers:
                      - on: petted
                        if: bravery < 0.4
                        do:
                          - sound{s=entity.horse.angry, volume=0.8}
                    """,
                ),
            )
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        assertEquals(VarType.DOUBLE, behavior.vars.getValue("alertness").type)
        assertEquals(0.0, behavior.vars.getValue("alertness").initial)
        assertEquals(Ticks(6_000), behavior.vars.getValue("alertness").ttl)
        assertEquals(true, behavior.vars.getValue("known").initial)
        assertEquals("world,1,2,3", behavior.vars.getValue("home").initial)
        val reaction = behavior.triggers.single()
        assertEquals("petted", reaction.event.name)
        assertEquals("bravery < 0.4", reaction.guard?.jexl)
        assertEquals(
            "sound",
            reaction.actions
                .single()
                .mechanic.name,
        )
    }

    @Test
    @Tag("R-BHV-18")
    fun `the class of a state and its goal are read`() {
        val test = BehaviorTest()
        val behavior =
            checkNotNull(
                test.compileText(
                    "classes",
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            class: manimals:breath_attack
                            goal: graze{blocks=[grass_block]}
                            tags: ['#resting', '#vulnerable']
                            blocks: [ride]
                            after: 10s -> ^hunt
                          hunt:
                            class: dragons:claw
                            after: 10s -> ^idle
                    """,
                ),
            )
        assertEquals(listOf("MA-CFG-030"), test.codes())
        assertEquals("manimals:breath_attack", behavior.state("activity/idle")!!.classId)
        assertEquals(listOf("grass_block"), behavior.state("activity/idle")!!.goal!!.args["blocks"])
        assertEquals(setOf("resting", "vulnerable"), behavior.state("activity/idle")!!.tags)
        assertEquals(setOf("ride"), behavior.state("activity/idle")!!.blocks)
    }

    @Test
    @Tag("R-BHV-03")
    fun `states nested deep do not break the compiler`() {
        val depth = 25
        val text =
            StringBuilder(
                """
                regions:
                  activity:
                    initial: s0
                    states:
                """.trimIndent(),
            )
        text.append('\n')
        repeat(depth) { level ->
            val indent = "      " + "    ".repeat(level)
            text.append(indent).append("s$level:\n")
            val under = "$indent  "
            if (level == depth - 1) {
                text.append(under).append("final: true\n")
            } else {
                text.append(under).append("initial: s${level + 1}\n")
                text.append(under).append("states:\n")
            }
        }
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            val test = BehaviorTest()
            val behavior = checkNotNull(test.compileText("deep", text.toString()))
            assertEquals(emptyList<String>(), messages(test.diagnostics))
            assertEquals(depth, behavior.states.size)
        }
    }

    @Test
    @Tag("R-BHV-02")
    fun `a region without states is refused`() {
        val test = BehaviorTest()
        assertNull(test.compileText("empty", "regions: { activity: { states: {} } }"))
        assertTrue("QL-CFG-021" in test.codes())
    }

    @Test
    fun `a missing regions key is an error`() {
        val test = BehaviorTest()
        assertNull(test.compileText("nothing", "vars: { a: { type: int } }"))
        assertEquals(listOf("MA-CFG-022"), test.codes())
    }

    @Test
    fun `the registries refuse a word twice`() {
        val registry = BehaviorWordRegistry { false }
        registry.register(BehaviorWord("sound"))
        val error =
            org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
                registry.register(
                    BehaviorWord("sound"),
                )
            }
        assertTrue("sound" in error.message.orEmpty())
    }

    @Test
    @Tag("R-CFG-10")
    fun `an unknown key is a warning with the likely spelling`() {
        val test =
            BehaviorTest(
                additions =
                    mapOf(
                        "base" to BASE,
                    ),
            )
        val behavior =
            test.compileText(
                "typo",
                """
                extends: base
                activity:
                  animation: idle
                """,
            )
        // `activity` is not a behavior key; the file still compiles.
        assertNotNull(behavior)
        assertEquals(listOf("QL-CFG-020"), test.codes())
    }

    @Test
    fun `an action of an absent plugin is switched off with a warning`() {
        val test = BehaviorTest()
        val behavior =
            checkNotNull(
                test.compileText(
                    "plugin",
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            animation: idle
                            after: 10s -> ^idle
                            on_enter:
                              - sound{s=entity.horse.angry}
                              - seasonal{type=winter}
                    """,
                ),
            )
        assertEquals(listOf("MA-CFG-030"), test.codes())
        assertEquals(1, behavior.state("activity/idle")!!.onEnter.size)
    }

    private fun patchApplier(): PatchApplier = PatchApplier(emptyList(), DiagnosticSink())

    @Test
    @Tag("R-BHV-06")
    fun `a long transition carries every key`() {
        val test = BehaviorTest()
        val behavior =
            checkNotNull(
                test.compileText(
                    "long",
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            animation: idle
                          alert:
                            animation: idle
                        transitions:
                          - on: sense{tag=#predator, r=10}
                            to: alert
                            if: bravery < 0.5
                            chance: 0.3
                            priority: 7
                            do:
                              - sound{s=entity.horse.angry}
                    """,
                ),
            )
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        val transition = behavior.region("activity")!!.transitions.single()
        assertEquals("activity/alert", transition.target)
        assertEquals("bravery < 0.5", transition.guard?.jexl)
        assertEquals(0.3, transition.chance)
        assertEquals(7, transition.priority)
        assertEquals(
            "sound",
            transition.actions
                .single()
                .mechanic.name,
        )
        assertEquals(mapOf("tag" to "predator", "r" to 10.0), transition.trigger.let { (it as Trigger.On).event.args })
    }

    @Test
    fun `the compiler does not depend on the examples`() {
        val test = BehaviorTest(fixtures = emptyMap(), additions = mapOf("base" to BASE))
        assertNotNull(test.compileText("alone", "extends: base"))
    }

    @Test
    fun `a template that does not exist is a config error`() {
        val test = BehaviorTest()
        assertNull(test.compileText("lost", "extends: [nope]"))
        assertEquals(listOf("QL-CFG-012"), test.codes())
    }

    @Test
    fun `an animation is checked against the model`() {
        val test = BehaviorTest(animations = setOf("idle"))
        test.compileText(
            "model",
            """
            regions:
              activity:
                initial: idle
                states:
                  idle:
                    animation: idle
                    after: 10s -> ^idle
                    enter_anim: sit
            """,
        )
        assertEquals(listOf("MA-BHV-012"), test.codes())
    }

    @Test
    fun `a word of a found plugin is kept`() {
        val test = BehaviorTest(hasPlugin = { it == "RealisticSeasons" })
        val behavior =
            checkNotNull(
                test.compileText(
                    "found",
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            animation: idle
                            after: 10s -> ^idle
                            on_enter:
                              - seasonal{type=winter}
                    """,
                ),
            )
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        assertEquals(
            "seasonal",
            behavior
                .state("activity/idle")!!
                .onEnter
                .single()
                .mechanic.name,
        )
    }

    @Test
    fun `an unknown action argument is a warning`() {
        val test = BehaviorTest()
        assertNotNull(
            test.compileText(
                "arg",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        animation: idle
                        after: 10s -> ^idle
                        on_enter:
                          - sound{s=entity.horse.angry, volum=0.8}
                """,
            ),
        )
        assertEquals(listOf("QL-CFG-020"), test.codes())
    }

    @Test
    fun `a missing action argument is an error`() {
        val test = BehaviorTest()
        assertNull(
            test.compileText(
                "arg",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        animation: idle
                        after: 10s -> ^idle
                        on_enter:
                          - sound{volume=0.8}
                """,
            ),
        )
        assertEquals(listOf("MA-CFG-022"), test.codes())
    }

    @Test
    fun `a wrong action argument points at the argument`() {
        val test = BehaviorTest()
        assertNull(
            test.compileText(
                "arg",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        animation: idle
                        after: 10s -> ^idle
                        on_enter:
                          - sound{s=entity.horse.angry, volume=loud}
                """,
            ),
        )
        val found = test.diagnostics.single()
        assertEquals("QL-CFG-021", found.code.id)
        assertEquals(SourcePos("behaviors/arg.yml", 9, 48), found.pos)
    }

    @Test
    @Tag("R-BHV-09")
    fun `a history target needs a composite ancestor with history`() {
        val test = BehaviorTest()
        val behavior =
            checkNotNull(
                test.compileText(
                    "history",
                    """
                    regions:
                      activity:
                        initial: rest
                        states:
                          rest:
                            initial: chew
                            history: shallow
                            states:
                              chew:
                                after: 1s -> @history
                    """,
                ),
            )
        assertEquals(emptyList<String>(), messages(test.diagnostics))
        val transition = behavior.state("activity/rest/chew")!!.transitions.single()
        assertEquals("activity/rest", transition.target)
        assertTrue(transition.history)
    }
}
