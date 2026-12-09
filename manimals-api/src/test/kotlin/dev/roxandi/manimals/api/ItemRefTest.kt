package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ItemRefTest {
    @Test
    fun `only the first colon separates the provider from the id`() {
        assertEquals(ItemRef("minecraft", "wheat"), ItemRef.parse("minecraft:wheat"))
        assertEquals(ItemRef("craftengine", "farm:egg"), ItemRef.parse("craftengine:farm:egg"))
        assertEquals("craftengine:farm:egg", ItemRef.parse("craftengine:farm:egg").toString())
    }

    @Test
    fun `a text without a provider is not a reference`() {
        assertNull(ItemRef.parse("wheat"))
        assertNull(ItemRef.parse(":wheat"))
        assertNull(ItemRef.parse("minecraft:"))
    }
}
