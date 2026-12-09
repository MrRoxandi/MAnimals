package dev.roxandi.manimals.modules.products.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** R-PRD-03: wool grows and gives whole items; R-PRD-04: a product item keeps its data in stable keys. */
class WoolAndItemTest {
    @Test
    @Tag("R-PRD-03")
    fun `wool grows with the ticks and never goes negative`() {
        assertEquals(1.5, Wool.grow(length = 0.0, ratePerTick = 0.001, elapsed = 1_500))
        assertEquals(0.0, Wool.grow(length = 0.5, ratePerTick = -0.1, elapsed = 100))
    }

    @Test
    @Tag("R-PRD-03")
    fun `a shearing gives one item per whole unit of wool`() {
        assertEquals(3, Wool.items(3.9))
        assertEquals(0, Wool.items(0.99))
        assertEquals(0, Wool.items(-2.0))
    }

    @Test
    @Tag("R-PRD-04")
    fun `a product item keeps its species, breed, quality and farm`() {
        val item = ProductItem("egg", "manimals:chicken", "leghorn", quality = 4, farm = "Ferma")

        val data = ProductItemFormat.encode(item)

        assertEquals(
            mapOf(
                "v" to "1",
                "product" to "egg",
                "species" to "manimals:chicken",
                "breed" to "leghorn",
                "quality" to "4",
                "farm" to "Ferma",
            ),
            data,
        )
        assertEquals(item, ProductItemFormat.decode(data))
    }

    @Test
    @Tag("R-PRD-04")
    fun `an item without a breed is written without the key and read back as no breed`() {
        val item = ProductItem("wool", "manimals:sheep", breed = null, quality = 1, farm = "Ferma")

        val data = ProductItemFormat.encode(item)

        assertEquals(false, data.containsKey("breed"))
        assertEquals(item, ProductItemFormat.decode(data))
    }

    @Test
    @Tag("R-PRD-04")
    fun `broken data is not read`() {
        val good = ProductItemFormat.encode(ProductItem("egg", "manimals:chicken", null, 3, "Ferma"))

        assertNull(ProductItemFormat.decode(good - "product"))
        assertNull(ProductItemFormat.decode(good - "farm"))
        assertNull(ProductItemFormat.decode(good + ("quality" to "6")))
        assertNull(ProductItemFormat.decode(good + ("quality" to "many")))
        assertNull(ProductItemFormat.decode(good + ("v" to "2")))
        assertNull(ProductItemFormat.decode(good - "v"))
    }
}
