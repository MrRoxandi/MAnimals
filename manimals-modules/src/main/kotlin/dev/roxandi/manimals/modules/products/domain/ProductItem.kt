package dev.roxandi.manimals.modules.products.domain

/**
 * The data of a product item (R-PRD-04): what it is, the species and the breed of the animal, the quality and the farm
 * it came from (the owner's name or a region). The item keeps these as flat text keys; the format is stable, so a
 * change of it needs a new [ProductItemFormat.VERSION] and a reader of the old one.
 */
public data class ProductItem(
    public val product: String,
    public val species: String,
    public val breed: String?,
    public val quality: Int,
    public val farm: String,
)

// TODO(Q-245): nothing writes this into the item yet, and the farm (owner name or region) is not read from the animal.

/** The flat text form of [ProductItem]; the plugin writes it into the data of the item. */
public object ProductItemFormat {
    /** The version of the keys, written as `v`. */
    public const val VERSION: Int = 1

    private const val KEY_VERSION = "v"
    private const val KEY_PRODUCT = "product"
    private const val KEY_SPECIES = "species"
    private const val KEY_BREED = "breed"
    private const val KEY_QUALITY = "quality"
    private const val KEY_FARM = "farm"
    private const val FIELDS = 3

    /** The keys of [item]; an empty breed is left out. */
    public fun encode(item: ProductItem): Map<String, String> =
        buildMap {
            put(KEY_VERSION, VERSION.toString())
            put(KEY_PRODUCT, item.product)
            put(KEY_SPECIES, item.species)
            item.breed?.let { put(KEY_BREED, it) }
            put(KEY_QUALITY, item.quality.toString())
            put(KEY_FARM, item.farm)
        }

    /** The item of [data], or null when a key is missing, the version is unknown or the quality is out of 1…5. */
    public fun decode(data: Map<String, String>): ProductItem? {
        val quality = data[KEY_QUALITY]?.toIntOrNull()?.takeIf { it in MIN_QUALITY..MAX_QUALITY }
        val fields = listOfNotNull(data[KEY_PRODUCT], data[KEY_SPECIES], data[KEY_FARM])
        if (data[KEY_VERSION] != VERSION.toString() || quality == null || fields.size < FIELDS) return null
        return ProductItem(fields[0], fields[1], data[KEY_BREED], quality, fields[2])
    }
}
