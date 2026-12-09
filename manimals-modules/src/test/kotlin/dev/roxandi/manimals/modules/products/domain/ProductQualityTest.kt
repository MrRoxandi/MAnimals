package dev.roxandi.manimals.modules.products.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** R-PRD-03: the quality of a product is 1…5 and follows the inputs by the formula of the defaults. */
@Tag("R-PRD-03")
class ProductQualityTest {
    @ParameterizedTest(name = "satisfaction {0}, comfort {1}, yield {2}, age {3} gives quality {4}")
    @CsvSource(
        // best inputs give the top of the scale
        "100, 100, 1.0, 1.0, 5",
        // nothing gives the bottom of the scale
        "0, 0, 0.0, 1.0, 1",
        // the defaults, half of everything: 0.5*0.5 + 0.3*0.5 + 0.2*0.5 = 0.5 gives 3
        "50, 50, 0.5, 1.0, 3",
        // the default yield of the animal alone is a middle quality: 0.2*0.5 = 0.1 gives 1 + round(0.4) = 1
        "0, 0, 0.5, 1.0, 1",
        // satisfaction alone: 0.5 gives 1 + round(2.0) = 3
        "100, 0, 0.0, 1.0, 3",
        // comfort alone: 0.3 gives 1 + round(1.2) = 2
        "0, 100, 0.0, 1.0, 2",
        // an old animal, the age share 0.5 halves a score of 0.9: 0.45 gives 1 + round(1.8) = 3
        "100, 100, 0.5, 0.5, 3",
        // a prime-age animal with the same inputs: 0.9 gives 1 + round(3.6) = 5
        "100, 100, 0.5, 1.0, 5",
        // out-of-range inputs are kept in their bounds: 0.5 + 0 + 0.2 = 0.7 gives 1 + round(2.8) = 4
        "150, -20, 2.0, 1.0, 4",
    )
    fun `the quality follows the inputs and stays in 1 to 5`(
        satisfaction: Double,
        comfort: Double,
        yield: Double,
        age: Double,
        expected: Int,
    ) {
        val quality = ProductQuality.of(QualityInput(satisfaction, comfort, yield, age))

        assertEquals(expected, quality)
    }

    @Test
    fun `custom weights change the quality`() {
        val input = QualityInput(satisfaction = 100.0, comfort = 0.0, yield = 0.0, age = 1.0)

        assertEquals(5, ProductQuality.of(input, QualityWeights(satisfaction = 1.0, comfort = 0.0, yield = 0.0)))
        assertEquals(1, ProductQuality.of(input, QualityWeights(satisfaction = 0.0, comfort = 1.0, yield = 0.0)))
    }

    @Test
    fun `the quality never leaves 1 to 5 whatever the weights are`() {
        val input = QualityInput(satisfaction = 100.0, comfort = 100.0, yield = 1.0, age = 1.0)

        assertEquals(
            MAX_QUALITY,
            ProductQuality.of(input, QualityWeights(satisfaction = 9.0, comfort = 9.0, yield = 9.0)),
        )
        assertEquals(MIN_QUALITY, ProductQuality.of(input, QualityWeights(0.0, 0.0, 0.0)))
    }
}
