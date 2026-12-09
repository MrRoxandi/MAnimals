package dev.roxandi.manimals.core.stations

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.ScalarNode

// R-TIME-02: a real hour of game time.
private const val TICKS_PER_HOUR = 72_000.0

private const val SEARCH_RADIUS = 16.0
private const val WATER_QUALITY = 3
private const val DIRT_PER_ANIMAL_HOUR = 0.25

// The blocks of the built-in content: a barrel feeds and a full cauldron waters (R-STN-02).
private val DEFAULT_BLOCKS =
    linkedMapOf(
        "minecraft:barrel" to "feed",
        "minecraft:water_cauldron" to "water",
    )

private val DEFAULT_CLEANING_ITEMS =
    listOf(
        "minecraft:wooden_shovel",
        "minecraft:stone_shovel",
        "minecraft:iron_shovel",
        "minecraft:golden_shovel",
        "minecraft:diamond_shovel",
        "minecraft:netherite_shovel",
    )

/**
 * The `stations` section of `config.yml`: how far an animal looks for a station, which blocks are which kind of
 * station, and the numbers of drinking and of the dirt of a stall (R-STN-01…03).
 */
public data class StationSettings(
    /** How far an animal looks for a station, in blocks (R-STN-01). */
    public val searchRadius: Double = SEARCH_RADIUS,
    /** The station type path of a block id, such as `minecraft:barrel` → `feed`. */
    public val blocks: Map<String, String> = DEFAULT_BLOCKS,
    /** The quality of a drink of water, 1…5. */
    public val waterQuality: Int = WATER_QUALITY,
    /** How much dirt one animal at a home station adds in an hour, 0…1. */
    public val dirtPerAnimalHour: Double = DIRT_PER_ANIMAL_HOUR,
    /** The items that clean a home station of its dirt (R-STN-03). */
    public val cleaningItems: List<String> = DEFAULT_CLEANING_ITEMS,
)

/** Reads `stations` of `config.yml`; a wrong value keeps its default and is reported. */
@Suppress("CyclomaticComplexMethod")
public fun stationSettings(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): StationSettings {
    val section = settings?.get("stations") as? MapNode ?: return StationSettings()
    val defaults = StationSettings()

    fun number(
        key: String,
        default: Double,
    ): Double {
        val raw = section[key] ?: return default
        val value = (raw as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        return value
            ?: default.also {
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "stations.$key is a number from 0", raw.pos)
            }
    }

    fun quality(
        key: String,
        default: Int,
    ): Int {
        val raw = section[key] ?: return default
        val value = (raw as? ScalarNode)?.value?.toIntOrNull()?.takeIf { it in 1..5 }
        return value
            ?: default.also {
                diagnostics +=
                    Diagnostic(DiagnosticCode.WRONG_VALUE, "stations.$key is a quality from 1 to 5", raw.pos)
            }
    }

    fun blockId(text: String): String = if (':' in text) text else "minecraft:$text"

    fun blocks(): Map<String, String> {
        val raw = section["blocks"] as? MapNode ?: return defaults.blocks
        return raw.entries
            .mapNotNull { (key, entry) ->
                (entry.value as? ScalarNode)?.value?.let { blockId(key) to it }
            }.toMap()
    }

    fun cleaning(): List<String> {
        val raw = section["cleaning_items"] ?: return defaults.cleaningItems
        val items =
            (raw as? ListNode)
                ?.items
                .orEmpty()
                .mapNotNull { (it as? ScalarNode)?.value }
                .map(::blockId)
        return items.ifEmpty {
            diagnostics +=
                Diagnostic(DiagnosticCode.WRONG_VALUE, "stations.cleaning_items is a list of items", raw.pos)
            defaults.cleaningItems
        }
    }

    return StationSettings(
        searchRadius = number("search_radius", defaults.searchRadius),
        blocks = blocks(),
        waterQuality = quality("water_quality", defaults.waterQuality),
        dirtPerAnimalHour = number("dirt_per_animal_hour", defaults.dirtPerAnimalHour),
        cleaningItems = cleaning(),
    )
}
