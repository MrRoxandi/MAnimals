package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

/** A sparse row indexed by the selected hotbar slot. No detached inventory to save after unload or transfer. */
internal object Bags : ModuleDataCodec<Map<Int, ItemStack>> {
    override val id = NamespacedId.of("bags")
    override val version = 1
    private val slots = (0 until HOTBAR_SIZE).associateWith { NamespacedKey("manimals", "slot_$it") }

    override fun encode(
        value: Map<Int, ItemStack>,
        into: PersistentDataContainer,
    ) {
        value.forEach { (index, item) ->
            into.set(slots.getValue(index), PersistentDataType.BYTE_ARRAY, item.serializeAsBytes())
        }
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): Map<Int, ItemStack> {
        require(version == this.version)
        return from.keys.associate { key ->
            val slot = requireNotNull(slots.entries.find { it.value == key })
            slot.key to ItemStack.deserializeBytes(requireNotNull(from.get(key, PersistentDataType.BYTE_ARRAY)))
        }
    }

    fun read(
        control: AnimalControl,
        animal: Animal,
    ): Map<Int, ItemStack>? =
        try {
            control.readData(animal, this).orEmpty()
        } catch (_: IllegalArgumentException) {
            null
        }

    fun drop(
        control: AnimalControl,
        event: AnimalDeathEvent,
    ) {
        val cargo = read(control, event.animal) ?: return
        if (cargo.isNotEmpty() && control.writeData(event.animal, this, emptyMap())) {
            cargo.values.forEach { event.location.world.dropItemNaturally(event.location, it) }
        }
    }

    fun swap(
        control: AnimalControl,
        animal: Animal,
        inventory: PlayerInventory,
    ) {
        val contents = read(control, animal) ?: return
        val index = inventory.heldItemSlot
        val stack = inventory.itemInOffHand
        val updated = if (stack.type.isAir) contents - index else contents + (index to stack.clone())
        if (control.writeData(animal, this, updated)) {
            inventory.setItemInOffHand(contents[index])
            control.save(animal)
        }
    }
}

private const val HOTBAR_SIZE = 9
