package dev.roxandi.manimals.bridge.roseloot

import dev.rosewood.roseloot.api.RoseLootAPI
import dev.rosewood.roseloot.loot.context.LootContextParams
import dev.roxandi.manimals.api.providers.LootContext
import org.bukkit.entity.LivingEntity
import dev.rosewood.roseloot.loot.context.LootContext as RoseLootContext

/** The call of RoseLoot behind an interface, so that the provider is testable without the plugin. */
internal interface RoseLootGlue {
    /** Drops the loot of [table] of the killed animal; false when RoseLoot has no such table. */
    fun drop(
        table: String,
        context: LootContext,
    ): Boolean
}

/**
 * The real API. `RoseLootAPI` is static and reaches the plugin that is not there in a unit test, so this class is
 * excluded from coverage in `gradle/coverage-thresholds.toml` and everything else of the bridge is tested.
 */
internal object BukkitRoseLootGlue : RoseLootGlue {
    override fun drop(
        table: String,
        context: LootContext,
    ): Boolean {
        val api = RoseLootAPI.getInstance()
        val lootTable = api.getLootTable(table) ?: return false
        val builder =
            RoseLootContext
                .builder()
                .put(LootContextParams.ORIGIN, context.location)
        // The table conditions may ask what entity died and who killed it.
        (context.entity as? LivingEntity)?.let { builder.put(LootContextParams.LOOTED_ENTITY, it) }
        context.killer?.let { builder.put(LootContextParams.LOOTER, it) }
        val loot = builder.build()
        // The context of the animal, as `%manimals_species%` and the other placeholders of a table (R-BRG-06).
        loot.addPlaceholder("manimals_species", context.species.id.value)
        context.breed?.let { loot.addPlaceholder("manimals_breed", it) }
        loot.addPlaceholder("manimals_weight", context.weight)
        loot.addPlaceholder("manimals_cause", context.cause)
        context.quality?.let { loot.addPlaceholder("manimals_quality", it) }
        api.getLoot(lootTable, loot).lootContents.dropAtLocation(context.location)
        return true
    }
}
