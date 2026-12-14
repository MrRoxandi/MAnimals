package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import dev.roxandi.quill.core.value.Distribution as QDistribution

private val POS = SourcePos("values.yml", 3, 7)

private fun scalar(
    text: String,
    type: ScalarType = ScalarType.STRING,
) = ScalarNode(text, type, POS)

private fun ticks(value: Long) = Ticks(value)

@Tag("R-CFG-09")
class ValueParserTest {
    private val diagnostics = mutableListOf<Diagnostic>()
    private val parser = ValueParser(diagnostics)

    /** [valid] texts give their values, [invalid] ones and non-scalars give QL-CFG-021 at the node. */
    private fun <T> table(
        parse: ValueParser.(RawNode) -> T?,
        valid: Map<String, T>,
        invalid: List<String>,
    ) {
        valid.forEach { (text, expected) -> assertEquals(expected, parser.parse(scalar(text)), text) }
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        val others =
            listOf(
                scalar("~", ScalarType.NULL),
                scalar("true", ScalarType.BOOL),
                ListNode(emptyList(), POS),
                MapNode(emptyMap(), POS),
            )
        (invalid.map { scalar(it) } + others).forEach { node ->
            diagnostics.clear()
            assertNull(parser.parse(node), node.toString())
            val diagnostic = diagnostics.single()
            assertEquals("QL-CFG-021", diagnostic.code.id, node.toString())
            assertEquals(POS, diagnostic.pos)
        }
    }

    @Test
    @Tag("R-TIME-02")
    fun `durations are ticks of real time, gd is a game day`() =
        table(
            ValueParser::duration,
            mapOf(
                "20t" to ticks(20),
                "30s" to ticks(600),
                "1.5s" to ticks(30),
                "2m" to ticks(2_400),
                "1h" to ticks(72_000),
                "2d" to ticks(3_456_000),
                "3gd" to ticks(72_000),
                "0s" to ticks(0),
                "0" to ticks(0),
            ),
            listOf(
                "",
                "5",
                "s",
                "-1s",
                "1.01s",
                "0.5t",
                "1x",
                "1 s",
                "1S",
                "1e3s",
                ".5s",
                "9999999999999999999d",
                "1".repeat(100_000) + "s",
            ),
        )

    @Test
    @Tag("R-TIME-02")
    fun `speeds are an amount per real time`() {
        table(
            ValueParser::rate,
            mapOf(
                "4/h" to Rate(4.0, ticks(72_000)),
                "2/s" to Rate(2.0, ticks(20)),
                "0.5/gd" to Rate(0.5, ticks(24_000)),
                "3/10m" to Rate(3.0, ticks(12_000)),
                "0/t" to Rate(0.0, ticks(1)),
            ),
            listOf("4", "/h", "4/", "-4/h", "4/x", "4/0s", "4/0", "4 / h", "4/h/h", "1e999/h", "a/h"),
        )
        assertEquals(4.0 / 72_000, Rate(4.0, ticks(72_000)).perTick)
    }

    @Test
    fun `densities are a count per radius in blocks`() =
        table(
            ValueParser::density,
            mapOf("6/4b" to Density(6.0, 4.0), "1.5/2.5b" to Density(1.5, 2.5), "0/1b" to Density(0.0, 1.0)),
            listOf("6/4", "6/b", "6/0b", "-6/4b", "6/-4b", "6b", "6/4m"),
        )

    @Test
    fun `ranges of numbers`() =
        table(
            ValueParser::numberRange,
            mapOf(
                "0.85..1.15" to ValueRange(0.85, 1.15),
                "-2..-1" to ValueRange(-2.0, -1.0),
                "3..3" to ValueRange(3.0, 3.0),
            ),
            listOf("1", "..1", "1..", "1..2..3", "1...2", "a..b", "1 .. 2", "20s..40s"),
        )

    @Test
    fun `ranges of durations`() =
        table(
            ValueParser::durationRange,
            mapOf(
                "20s..40s" to ValueRange(ticks(400), ticks(800)),
                "30s..2m" to ValueRange(ticks(600), ticks(2_400)),
                "0..1t" to ValueRange(ticks(0), ticks(1)),
            ),
            listOf("20s", "40s..20s", "20..40s", "20s..40", "1..2"),
        )

    @Test
    fun `distributions are normal or weighted`() =
        table(
            ValueParser::distribution,
            mapOf(
                "normal(1.0, 0.1)" to QDistribution.Normal(1.0, 0.1),
                "normal(-1,0)" to QDistribution.Normal(-1.0, 0.0),
                "weighted{a: 3, b: 1}" to QDistribution.Weighted(mapOf("a" to 3.0, "b" to 1.0)),
                "weighted{W:0.5,s:0}" to QDistribution.Weighted(mapOf("W" to 0.5, "s" to 0.0)),
                "uniform(1, 2)" to QDistribution.Uniform(1.0, 2.0),
            ),
            listOf(
                "normal(1)",
                "normal(1, -1)",
                "normal(1, 2, 3)",
                "normal(a, 1)",
                "normal 1, 2",
                "weighted{}",
                "weighted{a}",
                "weighted{a: -1}",
                "weighted{a: 0}",
                "weighted{a: 1, a: 2}",
                "weighted{: 1}",
                "weighted{a b: 1}",
                "weighted{a: 1,}",
                "weighted(a: 1)",
                "1.0",
            ),
        )

    @Test
    fun `chances are a share or a percentage`() =
        table(
            ValueParser::chance,
            mapOf("0.05" to 0.05, "5%" to 0.05, "0" to 0.0, "1" to 1.0, "100%" to 1.0, "0.5%" to 0.005),
            listOf("5", "-0.1", "101%", "%", "5 %", "NaN", ".5", "a"),
        )

    @Test
    fun `items and loot tables are provider and id`() =
        table(
            ValueParser::providedId,
            mapOf(
                "minecraft:saddle" to ProvidedId("minecraft", "saddle"),
                "craftengine:farm:egg" to ProvidedId("craftengine", "farm:egg"),
                "roseloot:chicken" to ProvidedId("roseloot", "chicken"),
                "craftengine:dragons/drake_egg" to ProvidedId("craftengine", "dragons/drake_egg"),
            ),
            listOf(
                "saddle",
                ":saddle",
                "minecraft:",
                "a::b",
                "Minecraft:saddle",
                "minecraft:a b",
                "#a:b",
                "a" + ":b".repeat(100_000) + ":",
            ),
        )

    @Test
    fun `tags in tag fields are bare names`() =
        table(
            ValueParser::tag,
            mapOf("#grain" to "grain", "#predator" to "predator", "#farm:grain" to "farm:grain"),
            listOf("predator", "", "a b", "Grain"),
        )

    @Test
    fun `formulas start with an equals sign`() =
        table(
            ValueParser::formula,
            mapOf("=0.3 + docility * 0.5" to Formula("0.3 + docility * 0.5")),
            listOf("0.3", "=", "=   ", " =1"),
        )

    @Test
    fun `a whole-value constant is replaced by its value`() {
        val constants =
            mapOf(
                "egg_every" to scalar("1d"),
                "broken" to scalar("often"),
                "nested" to scalar("\${egg_every}"),
                "list" to ListNode(emptyList(), POS),
            )
        val withConstants = ValueParser(diagnostics, constants)
        assertEquals(ticks(1_728_000), withConstants.duration(scalar("\${egg_every}")))
        assertEquals(emptyList<Diagnostic>(), diagnostics)

        mapOf("broken" to "QL-CFG-021", "nested" to "QL-CFG-021", "list" to "QL-CFG-021", "nope" to "QL-CFG-011")
            .forEach { (name, code) ->
                diagnostics.clear()
                assertNull(withConstants.duration(scalar("\${$name}")), name)
                val diagnostic = diagnostics.single()
                assertEquals(code, diagnostic.code.id, name)
                assertEquals(POS, diagnostic.pos)
                assertEquals(name in diagnostic.message, name in setOf("nope", "broken", "list"), diagnostic.message)
            }
    }

    @Test
    fun `a constant that names itself ends instead of recursing`() {
        val withConstants = ValueParser(diagnostics, mapOf("loop" to scalar("\${loop}")))
        assertNull(withConstants.duration(scalar("\${loop}")))
        assertEquals("QL-CFG-021", diagnostics.single().code.id)
    }

    @Test
    fun `tags of a behavior argument keep their namespace without a hash`() =
        table(
            ValueParser::tag,
            mapOf("#grain" to "grain", "#manna:open" to "manna:open"),
            listOf("a b", "Grain", "predator"),
        )

    @Test
    fun `long values are shortened in messages`() {
        parser.chance(scalar("x".repeat(10_000)))
        assertTrue(diagnostics.single().message.length < 200)
    }

    @Test
    fun `values of the example configs`() {
        val fixtures = Fixtures.all()

        fun load(name: String) = YamlLoader.load(name, fixtures.getValue(name)).root!!

        fun RawNode.at(path: String): RawNode = path.split('.').fold(this) { node, key -> (node as MapNode)[key]!! }

        val chicken = load("species/chicken.yml")
        assertEquals(Rate(4.0, ticks(72_000)), parser.rate(chicken.at("needs.hunger.decay")))
        assertEquals(Density(6.0, 4.0), parser.density(chicken.at("needs.comfort.crowding")))
        assertEquals(ticks(30 * 1_728_000L), parser.duration(chicken.at("genes.lifespan.min")))
        assertEquals(0.1, parser.chance(chicken.at("products.feather.chance")))
        assertEquals(ProvidedId("craftengine", "farm:egg"), parser.providedId(chicken.at("products.egg.item")))
        assertEquals(ProvidedId("roseloot", "chicken"), parser.providedId(chicken.at("death_loot")))
        assertEquals(ticks(0), parser.duration(load("species/horse.yml").at("reproduction.cooldown.male")))
        assertEquals(
            ValueRange(ticks(400), ticks(800)),
            parser.durationRange(load("behaviors/grazer.yml").at("params.chew_time")),
        )

        val template = load("templates/farm_bird.yml")
        val params = (template.at("params") as MapNode).entries.mapValues { it.value.value }
        val withParams = ValueParser(diagnostics, params)
        assertEquals(ticks(1_728_000), withParams.duration(template.at("products.egg.every")))
        assertEquals(ProvidedId("minecraft", "egg"), withParams.providedId(template.at("products.egg.item")))
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `parsing a formatted duration or speed gives it back`() {
        val random = SeededRandom(7)
        val units = TimeUnit.entries

        fun anyTicks() = Ticks((1 + random.nextInt(100_000)) * units[random.nextInt(units.size)].ticks)
        val durations = listOf(Ticks(0), Ticks(1), Ticks(Long.MAX_VALUE)) + List(5_000) { anyTicks() }
        durations.forEach { assertEquals(it, parser.duration(scalar(it.format())), it.format()) }

        val amounts = listOf(0.0, 1.0, 1e-20, 1e30, Double.MAX_VALUE) + List(5_000) { random.nextDouble() * 1000 }
        amounts.forEach { amount ->
            val rate = Rate(amount, anyTicks())
            assertEquals(rate, parser.rate(scalar(rate.format())), rate.format())
        }
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        assertEquals("4/h", Rate(4.0, ticks(72_000)).format())
        assertEquals("1gd", ticks(24_000).format())
        assertEquals("90s", ticks(1_800).format())
    }
}
