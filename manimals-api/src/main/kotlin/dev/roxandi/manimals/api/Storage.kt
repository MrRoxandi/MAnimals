package dev.roxandi.manimals.api

import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** An animal that is kept in an item: the saved entity under the [token] of the item (R-OWN-03). */
public class StoredAnimal(
    public val token: UUID,
    public val owner: UUID,
    public val species: NamespacedId,
    public val name: String?,
    public val data: ByteArray,
    public val tick: Long,
    public val pending: String? = null,
)

/** The table of stored animals. An animal leaves it once only, whichever copy of the item is used. */
public interface StoredAnimals {
    /** Atomically reserve a spawn, keeping the snapshot until confirmation. */
    public fun claim(
        token: UUID,
        expected: String?,
        pending: String?,
    ): Boolean

    /** Delete only the snapshot reserved by this attempt. */
    public fun confirm(
        token: UUID,
        pending: String,
    ): Boolean

    /** Saves [entry]; false when the token is taken or the database refused it. */
    public fun put(entry: StoredAnimal): Boolean

    /** Removes and returns the entry of [token]; of two callers at once only one gets it, the other gets null. */
    public fun take(token: UUID): StoredAnimal?

    /** The entry of [token] without removing it. */
    public fun get(token: UUID): StoredAnimal?

    /** Every entry of [owner]. */
    public fun of(owner: UUID): List<StoredAnimal>
}

/** Putting an animal into an item and letting it out (P4-03). */
public interface Storage {
    /**
     * Turns [animal] into an item for [player] who may manage it. The animal leaves the world and the item goes to the
     * inventory. Null when the player may not, the animal is not loaded or the database is off.
     */
    public fun store(
        animal: Animal,
        player: Player,
    ): ItemStack?

    /** The token of [item], or null when it holds no animal. */
    public fun token(item: ItemStack): UUID?

    /** Lets the animal of [item] out at [at]. Null when it was already let out, or the server refused the spawn. */
    public fun release(
        item: ItemStack,
        at: Location,
    ): Animal?
}
