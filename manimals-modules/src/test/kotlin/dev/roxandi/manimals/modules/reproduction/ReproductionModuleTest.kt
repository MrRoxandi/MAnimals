package dev.roxandi.manimals.modules.reproduction

import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.Imprint
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.modules.reproduction.domain.Incubation
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockbukkit.mockbukkit.MockBukkit
import java.util.UUID

class ReproductionModuleTest {
    private val horse = NamespacedId.of("horse")
    private val genes =
        Offspring(
            mapOf("speed" to Gene.Number(0.25), "color" to Gene.Alleles("B", "s")),
            setOf("fast"),
            mapOf("bravery" to 0.6),
        )

    @BeforeEach
    fun start() {
        MockBukkit.mock()
    }

    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    @Test
    @Tag("R-LIFE-07")
    fun `pregnancy and parental data survive a PDC round trip`() {
        val sire = ParentSnapshot(UUID(0, 1), horse, genes)
        val state = BreedingState(120, pregnancy = Pregnancy(sire, horse, due = 100, seed = 4, laid = 2))
        val container = ItemStack(Material.EGG).itemMeta.persistentDataContainer
        ReproductionData.encode(state, container)
        assertEquals(state, ReproductionData.decode(1, container))
    }

    @Test
    @Tag("R-LIFE-08")
    fun `fertile egg carries inherited values and thermal progress when the item is copied`() {
        val item = ItemStack(Material.EGG)
        assertNull(item.itemMeta.persistentDataContainer.egg())
        val egg = FertileEgg(UUID(0, 3), horse, horse, UUID(0, 1), UUID(0, 2), genes, Incubation(34, 3))
        val farm = egg.copy(profile = "farm")
        item.editMeta { it.persistentDataContainer.writeEgg(farm) }
        assertEquals(
            farm,
            item
                .clone()
                .itemMeta.persistentDataContainer
                .egg(),
        )
        item.editMeta { it.persistentDataContainer.writeEgg(egg) }
        assertEquals(
            egg,
            item
                .clone()
                .itemMeta.persistentDataContainer
                .egg(),
        )
    }

    @Test
    @Tag("R-LIFE-09")
    fun `imprinting preserves the player's identity and trust`() {
        val saved = BreedingState(imprint = Imprint(UUID(0, 2), 80.0, true))
        val container = ItemStack(Material.EGG).itemMeta.persistentDataContainer
        ReproductionData.encode(saved, container)
        assertEquals(saved, ReproductionData.decode(1, container))
    }

    @Test
    fun `broken egg data is refused`() {
        val egg = FertileEgg(UUID(0, 3), horse, horse, UUID(0, 1), UUID(0, 2), genes, Incubation(1, 2))
        val stack = ItemStack(Material.EGG)
        stack.editMeta { it.persistentDataContainer.writeEgg(egg) }
        val container = stack.itemMeta.persistentDataContainer
        val section =
            container.get(
                org.bukkit.NamespacedKey("manimals", "fertile_egg"),
                org.bukkit.persistence.PersistentDataType.TAG_CONTAINER,
            )!!
        section.set(org.bukkit.NamespacedKey("manimals", "version"), org.bukkit.persistence.PersistentDataType.LONG, 9L)
        container.set(
            org.bukkit.NamespacedKey("manimals", "fertile_egg"),
            org.bukkit.persistence.PersistentDataType.TAG_CONTAINER,
            section,
        )
        assertThrows<IllegalArgumentException> { container.egg() }
        section.set(org.bukkit.NamespacedKey("manimals", "version"), org.bukkit.persistence.PersistentDataType.LONG, 1L)
        section.remove(org.bukkit.NamespacedKey("manimals", "dam"))
        container.set(
            org.bukkit.NamespacedKey("manimals", "fertile_egg"),
            org.bukkit.persistence.PersistentDataType.TAG_CONTAINER,
            section,
        )
        assertThrows<IllegalArgumentException> { container.egg() }
        val genes =
            section.get(
                org.bukkit.NamespacedKey("manimals", "genes"),
                org.bukkit.persistence.PersistentDataType.TAG_CONTAINER,
            )!!
        genes.set(
            org.bukkit.NamespacedKey("manimals", "color"),
            org.bukkit.persistence.PersistentDataType.LIST
                .strings(),
            listOf("B"),
        )
        section.set(
            org.bukkit.NamespacedKey("manimals", "genes"),
            org.bukkit.persistence.PersistentDataType.TAG_CONTAINER,
            genes,
        )
        section.set(
            org.bukkit.NamespacedKey("manimals", "dam"),
            org.bukkit.persistence.PersistentDataType.STRING,
            UUID(0, 2).toString(),
        )
        container.set(
            org.bukkit.NamespacedKey("manimals", "fertile_egg"),
            org.bukkit.persistence.PersistentDataType.TAG_CONTAINER,
            section,
        )
        assertThrows<IllegalArgumentException> { container.egg() }
    }
}
