package dev.roxandi.manimals.bridge.roseloot

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.LootContext
import dev.roxandi.manimals.api.providers.LootProvider

/** The loot table of RoseLoot behind a `death_loot: roseloot:<table>` of a species (R-BRG-06). */
internal class RoseLootProvider(
    private val glue: RoseLootGlue,
) : LootProvider {
    override val id: NamespacedId = NamespacedId.of("roseloot")

    override val namespace: String get() = NAMESPACE

    override fun drop(
        table: String,
        context: LootContext,
    ): Boolean = glue.drop(table, context)
}

internal const val NAMESPACE = "roseloot"
