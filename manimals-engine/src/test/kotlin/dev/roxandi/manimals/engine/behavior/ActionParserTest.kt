package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.testRegistry
import dev.roxandi.manimals.testkit.VirtualClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ActionParserTest {
    private val diagnostics = mutableListOf<Diagnostic>()
    private val values = ValueParser(diagnostics)
    private val parser =
        ActionParser(
            diagnostics,
            behaviorRegistries(),
            ExpressionCompiler(testRegistry(), VirtualClock()) {},
            values,
        )

    private fun actions(vararg lines: String): List<Action> {
        val text = "items:\n" + lines.joinToString("\n") { "  - $it" }
        return parser.actions(behaviorYaml(text)["items"])
    }

    private fun codes() = diagnostics.map { it.code.id }

    @Test
    fun `only goal and mechanic target arguments resolve targeters and preserve their spelling`() {
        val words = behaviorRegistries()
        val targeters =
            object : BehaviorWords by words.targeters {
                override fun reserved(id: String) = id == "herd"
            }
        val schema = wordSchema { required("target", ValueType.TEXT) }
        val moves = BehaviorWordRegistry { false }.apply { register(BehaviorWord("follow", schema)) }
        val events = BehaviorWordRegistry { false }.apply { register(BehaviorWord("signal", schema)) }
        val goals = BehaviorWordRegistry { false }.apply { register(BehaviorWord("follow", schema)) }
        val checked =
            ActionParser(
                diagnostics,
                BehaviorRegistries(moves, targeters, events, words.states, goals),
                ExpressionCompiler(testRegistry(), VirtualClock()) {},
                values,
            )
        val input =
            behaviorYaml(
                """
                goal: follow{target=@herd}
                actions: ['follow{target=herd}', 'follow{target=@self}', 'follow{target=self} @herd']
                event: signal{target=herd}
                """,
            )
        assertEquals("@herd", checked.goal(checkNotNull(input["goal"]))?.args?.get("target"))
        val targets = checked.actions(input["actions"]).map { it.mechanic.args["target"] }
        assertEquals(listOf("herd", "@self", "self"), targets)
        assertEquals("herd", checked.event(checkNotNull(input["event"]))?.args?.get("target"))
        assertEquals(listOf("MA-BHV-013", "MA-BHV-013", "MA-BHV-013"), codes())
        assertEquals(listOf(1, 2, 2), diagnostics.map { it.pos.line })
    }

    @Test
    @Tag("R-BHV-05")
    fun `the action lines of the reference compile`() {
        val parsed =
            actions(
                "animation{name=sniff} @self",
                "sound{s=entity.horse.angry, volume=0.8} @self ?mood=anger",
                "emotion{type=fear, add=0.4} @herd{r=8} ?bravery<0.5",
                "signal{name=danger} @herd{r=12} ~10t",
                "give_item{item=craftengine:farm:egg, amount=1} @station{type=nest, r=4}",
            )
        assertEquals(emptyList<String>(), codes())
        assertEquals(5, parsed.size)

        val sound = parsed[1]
        assertEquals("sound", sound.mechanic.name)
        assertEquals(mapOf("s" to "entity.horse.angry", "volume" to 0.8), sound.mechanic.args)
        assertEquals("self", sound.targeter!!.name)
        assertEquals("mood == 'anger'", sound.condition?.jexl)

        val emotion = parsed[2]
        assertEquals(mapOf("type" to "fear", "add" to 0.4), emotion.mechanic.args)
        assertEquals(mapOf("r" to 8.0), emotion.targeter!!.args)
        assertEquals("bravery < 0.5", emotion.condition?.jexl)

        assertEquals(Ticks(10), parsed[3].delay)
        assertEquals(mapOf("name" to "danger"), parsed[3].mechanic.args)
        assertEquals(mapOf("type" to "nest", "r" to 4.0), parsed[4].targeter!!.args)
    }

    @Test
    fun `a word without arguments and without a targeter is allowed`() {
        val parsed = actions("throw_rider").single()
        assertEquals("throw_rider", parsed.mechanic.name)
        assertNull(parsed.targeter)
        assertNull(parsed.condition)
        assertNull(parsed.delay)
        assertEquals(emptyList<String>(), codes())
    }

    @Test
    fun `the long form of an action keeps every key`() {
        val parsed =
            parser
                .actions(
                    behaviorYaml(
                        """
                    items:
                      - mechanic: sound
                        s: entity.horse.angry
                        volume: 0.8
                        target: '@herd{r=8}'
                        if: bravery < 0.5
                        delay: 2s
                    """,
                    )["items"],
                ).single()
        assertEquals("sound", parsed.mechanic.name)
        assertEquals(mapOf("s" to "entity.horse.angry", "volume" to 0.8), parsed.mechanic.args)
        assertEquals("herd", parsed.targeter!!.name)
        assertEquals(mapOf("r" to 8.0), parsed.targeter.args)
        assertEquals("bravery < 0.5", parsed.condition?.jexl)
        assertEquals(Ticks(40), parsed.delay)
        assertEquals(emptyList<String>(), codes())
    }

    @Test
    @Tag("R-BHV-11")
    fun `an unknown mechanic or targeter is MA-BHV-011`() {
        assertTrue(actions("dance{}").isEmpty())
        assertEquals(listOf("MA-BHV-011"), codes())
        assertTrue(
            diagnostics
                .single()
                .hint
                .orEmpty()
                .contains("damaged") || diagnostics.single().hint == null,
        )

        diagnostics.clear()
        assertTrue(actions("sound{s=entity.horse.angry} @ghost").isEmpty())
        assertEquals(listOf("MA-BHV-011"), codes())
    }

    @Test
    fun `a broken line is a diagnostic at the broken part`() {
        val broken =
            listOf(
                "sound{s=entity.horse.angry",
                "sound{s=}",
                "sound{s=entity.horse.angry} extra",
                "sound{s=entity.horse.angry} ?",
                "sound{s=entity.horse.angry} ~soon",
                "sound{s=entity.horse.angry} @self @herd",
            )
        broken.forEach {
            diagnostics.clear()
            assertTrue(actions(it).isEmpty(), it)
            assertEquals(listOf("QL-CFG-021"), codes(), it)
        }
    }

    @Test
    fun `a wrong argument points at the argument`() {
        val parsed = actions("sound{s=entity.horse.angry, volume=loud}").single()
        assertEquals("sound", parsed.mechanic.name)
        assertEquals(mapOf("s" to "entity.horse.angry"), parsed.mechanic.args)
        val found = diagnostics.single()
        assertEquals("QL-CFG-021", found.code.id)
        // Line 2 is `  - sound{...}`; the column is that of `loud`.
        assertEquals(2, found.pos.line)
        assertEquals(40, found.pos.column)
    }

    @Test
    fun `an unknown argument is a warning and a missing one is an error`() {
        val parsed = actions("sound{s=entity.horse.angry, volum=0.8}").single()
        assertEquals(mapOf("s" to "entity.horse.angry"), parsed.mechanic.args)
        assertEquals(listOf("QL-CFG-020"), codes())

        diagnostics.clear()
        assertEquals(mapOf("volume" to 0.8), actions("sound{volume=0.8}").single().mechanic.args)
        assertEquals(listOf("MA-CFG-022"), codes())
    }

    @Test
    fun `a word of an absent plugin switches the action off`() {
        assertTrue(actions("seasonal{type=winter}").isEmpty())
        assertEquals(listOf("MA-CFG-030"), codes())
    }

    @Test
    fun `a list inside a value survives the commas`() {
        val parsed = actions("goal{blocks=[grass_block, tall_grass]}").single()
        assertEquals("goal", parsed.mechanic.name)
        assertEquals(mapOf("blocks" to listOf("grass_block", "tall_grass")), parsed.mechanic.args)
        assertEquals(emptyList<String>(), codes())
    }

    @Test
    fun `a list where a line is expected is an error`() {
        assertNull(parser.action(behaviorYaml("a: [b]")["a"]!!))
        assertEquals(listOf("QL-CFG-021"), codes())
    }

    @Test
    fun `an event is read with its arguments`() {
        val damaged = parser.event(behaviorYaml("on: damaged{by=player}")["on"]!!)
        assertEquals("damaged", damaged!!.name)
        assertEquals(mapOf("by" to "player"), damaged.args)

        diagnostics.clear()
        val signal = parser.event(behaviorYaml("on: signal:panic")["on"]!!)
        assertEquals("signal", signal!!.name)
        assertEquals(mapOf("name" to "panic"), signal.args)
        assertEquals(emptyList<String>(), codes())
    }
}
