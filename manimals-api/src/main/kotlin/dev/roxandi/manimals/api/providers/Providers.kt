package dev.roxandi.manimals.api.providers

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.RegistryEntry
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * A `provider:id` reference of a content file, such as `minecraft:wheat` or `craftengine:farm:egg`. The id of a
 * provider may itself have a namespace, so only the first colon separates the provider.
 */
public data class ItemRef(
    public val provider: String,
    public val id: String,
) {
    override fun toString(): String = "$provider:$id"

    public companion object {
        /** Null when [text] has no `provider:` prefix. */
        public fun parse(text: String): ItemRef? {
            val colon = text.indexOf(':')
            if (colon <= 0 || colon == text.lastIndex) return null
            return ItemRef(text.substring(0, colon), text.substring(colon + 1))
        }
    }
}

/**
 * Gives items of another plugin or of the vanilla game. The `minecraft:` provider is always there; a bridge adds
 * one for its plugin, and a word of an absent plugin is switched off with a warning.
 */
public interface ItemProvider {
    /** The namespace its ids are written with, without the colon: `minecraft`, `craftengine`. */
    public val namespace: String

    /**
     * [amount] of the item [id] of this provider, without the namespace, or null when the provider has no such item.
     * Call it on the thread of the server: a plugin may build its item lazily.
     */
    public fun item(
        id: String,
        amount: Int,
    ): ItemStack?

    /** The id of this provider that [stack] is, without the namespace, or null when it is not its item. */
    public fun idOf(stack: ItemStack): String?

    /** The id of this provider that the block at [block] is, without the namespace, or null. */
    public fun blockIdAt(block: Block): String?
}

/**
 * Every [ItemProvider] of the server, by namespace. The registry is frozen after the modules have loaded, like the
 * registries of types; the vanilla provider is there from the start.
 */
public interface ItemProviders {
    /** Adds [provider]; a second one of the same namespace throws [IllegalStateException]. */
    public fun register(provider: ItemProvider)

    /** The provider of [namespace], or null when no plugin offers it. */
    public fun get(namespace: String): ItemProvider?

    /** Every provider, the bridges first, so that a custom item wins over its vanilla base. */
    public fun all(): Collection<ItemProvider>

    /** The item of [ref], or null when its provider is absent or has no such item. */
    public fun item(
        ref: ItemRef,
        amount: Int,
    ): ItemStack?

    /** The item of [stack] as a reference of its provider, or null when no provider claims it. */
    public fun refOf(stack: ItemStack): ItemRef?
}

/**
 * Gives the loot table of another plugin. The core always has its own drop, so a server without the loot plugin
 * still gets the drops of a species.
 */
public interface LootProvider : RegistryEntry {
    /** The namespace its tables are written with in `death_loot:`, such as `roseloot`. */
    public val namespace: String

    /**
     * Drops the loot of [table] of a killed animal, described by [context], at its place (R-BRG-06). Call it on the
     * thread of the body. False when the plugin has no such table, so the own `drops:` of the species are used.
     */
    public fun drop(
        table: String,
        context: LootContext,
    ): Boolean
}

/**
 * The animal a [LootProvider] describes the death of (R-BRG-06): what it was, how heavy it was and what killed it.
 */
public data class LootContext(
    public val animal: Animal,
    public val species: CompiledSpecies,
    public val breed: String?,
    /** The weight as a share 0…1 of the best weight of the species (R-NEED-03). */
    public val weight: Double,
    /** The reason of the death, one of [dev.roxandi.manimals.api.DeathCauses]. */
    public val cause: String,
    /** Who killed the animal, or null for a death without an attacker. */
    public val killer: Entity?,
    /** The dying body; it is still there while the loot is rolled. */
    public val entity: Entity,
    public val location: Location,
    /** The quality of its products (R-PRD-04), or null until the products module keeps one. */
    public val quality: Int? = null,
)

/**
 * Tells the season and the temperature of a world. A bridge registers one when its plugin is installed, and then the
 * content may use `season`, `temperature` and `season_change`; without one the core reports no season and these words
 * are off (R-BRG-02). There is no calendar of MAnimals itself.
 */
public interface SeasonProvider : RegistryEntry {
    /**
     * The season of [world] now: one of [Seasons], or null when the plugin has no calendar for that world. Call it on
     * the thread of the world.
     */
    public fun season(world: World): String?

    /**
     * The temperature at [location] in degrees Celsius, as the plugin computes it from the season, the biome and the
     * height, or null when it has no value for that place. Call it on the thread of the world.
     */
    public fun temperature(
        world: World,
        location: Location,
    ): Double?
}

/** The seasons a [SeasonProvider] reports, in the order of the year. */
public object Seasons {
    public const val SPRING: String = "spring"
    public const val SUMMER: String = "summer"
    public const val AUTUMN: String = "autumn"
    public const val WINTER: String = "winter"

    /** Every season, as `season` and the `seasons:` multipliers of a species write them. */
    public val ALL: List<String> = listOf(SPRING, SUMMER, AUTUMN, WINTER)
}

/**
 * Replaces `%…%` placeholders of another plugin in text and in expressions. The core always has an implementation
 * that leaves an unknown placeholder as it is; the bridge of the plugin replaces it by one that asks the plugin.
 */
public interface PlaceholderProvider : RegistryEntry {
    /** [text] with the placeholders of the plugin replaced for [player]; null when the text is not about a player. */
    public fun replace(
        text: String,
        player: Player?,
    ): String
}

/** The flags of regions that the protection bridge gives to a server (R-BRG-04). */
public object ProtectionFlags {
    public const val RIDE: String = "manimals-ride"
    public const val FLY: String = "manimals-fly"
    public const val BREED: String = "manimals-breed"
    public const val WILD_SPAWN: String = "manimals-wild-spawn"
    public const val DAMAGE: String = "manimals-damage"

    public const val THEFT: String = "manimals-theft"
    public const val PET_ENTER: String = "manimals-pet-enter"
    public const val RECALL: String = "manimals-recall"
    public val ALL: List<String> = listOf(RIDE, FLY, BREED, WILD_SPAWN, DAMAGE, THEFT, PET_ENTER, RECALL)
}

/**
 * Tells what the regions of a protection plugin allow (R-BRG-04). Without a provider everything is allowed and no flag
 * is registered. Call it on the thread of the place that is asked about.
 */
public interface ProtectionProvider : RegistryEntry {
    /** Whether [flag], one of [ProtectionFlags], allows the action at [location] for [player] (null: anybody). */
    public fun allowed(
        flag: String,
        location: Location,
        player: Player? = null,
    ): Boolean

    /** The names of the regions that cover [location]. */
    public fun regions(location: Location): Set<String>
}
