package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.testkit.GoldenFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

// Every expression of docs/examples, with the parameters of grazer.yml and horse.yml substituted.
private val EXAMPLE_CONDITIONS =
    listOf(
        "block_below in [grass_block]",
        "block_below in [grass_block, tall_grass, craftengine:farm:hay_bale]",
        "!(block_below in [grass_block])",
        "mood=calm",
        "night & need(energy) > 0.6 & sheltered",
        "need(hunger) < 0.1",
        "mood=alert",
        "activity in [rest, sleep]",
        "bravery < 0.3",
        "mood in [fear, anger] & !ridden",
        "weather = rain",
    )

private val EXAMPLE_SCORES =
    listOf(
        "need(hunger) * 1.2",
        "need(hunger)",
        "need(thirst) * 1.3",
        "0.25 + state_time / 60s",
        "1.0",
        "0.2 * curiosity",
        "0.3 + docility * 0.5",
    )

private val OTHER_CONDITIONS =
    listOf(
        "bravery<0.4",
        "need(hunger) in 0.2..0.5",
        "state_time >= 30s",
        "age < 2m | trust >= 0.5",
        "posture != lie",
        "stage = adult & owner_near(8)",
        "near(#predator, 16)",
        "holding(#grain) & holding(minecraft:apple)",
        "near(wolf, 4) | near(minecraft:fox, 4)",
        "near('fantasy/griffin', 4)",
        "block_below = minecraft:dirt",
        "biome in ['minecraft:plains', forest]",
        "mood = 'panic' or mood == \"fear\"",
        "not night and owner_online",
        "(night | !sheltered) & light < 7",
        "random() < 0.5",
        "has_tag(shy) && in_water",
        "emotion(fear) > 0.8",
        "var(count) >= 3",
        "var(name) = bob",
        "var(flag) & night",
        "var(count) = trust",
        "time % 24000 > 12000",
        "mood =~ [fear] & weather !~ [rain, thunder]",
        "light in [0, 15]",
        "papi('%player_level%') > 5",
        "region(spawn)",
        "stage = trust",
        "mood = posture",
        "night = false",
        "light eq 7 or light ne 8 or light lt 9 or light le 9 or light gt 1 or light ge 1",
        "(night ? 0.2 : 0.8) < trust",
    )

private val OTHER_FORMULAS =
    listOf(
        "clamp(need(hunger) - trait(bravery), 0, 1)",
        "lerp(0.1, gene(speed), docility)",
        "min(trust, 0.5) + max(-age, 1gd) + curve(bite, light)",
        "var(count) * 2",
        "night ? 1 : -(trust)",
    )

@Tag("R-EXP-01")
class ShortSyntaxTest {
    @Test
    fun `the short syntax turns into JEXL`() {
        val compiling = Compiling()
        val conditions = (EXAMPLE_CONDITIONS + OTHER_CONDITIONS).map { it to compiling.condition(it)?.jexl }
        val formulas = (EXAMPLE_SCORES + OTHER_FORMULAS).map { it to compiling.formula(it)?.jexl }

        assertEquals(emptyList<Any>(), compiling.diagnostics)
        assertTrue(conditions.size + formulas.size >= 40)
        val table = (conditions + formulas).joinToString("") { "${it.first}  =>  ${it.second}\n" }
        GoldenFile.assertMatches("expressions.txt", table)
    }
}
