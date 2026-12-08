package dev.roxandi.manimals.engine.config

/** A cut of the species file, close to `species/chicken.yml`, with two bridges. */
internal fun testRegistry(vararg plugins: String): SchemaRegistry {
    val registry = SchemaRegistry { it in plugins }
    registry.provider("craftengine", plugin = "CraftEngine")
    registry.provider("roseloot", plugin = "RoseLoot")
    registry.section("name", ValueType.TEXT)
    registry.section("body", bodySchema, required = true)
    registry.section("needs", map(needSchema))
    registry.section("products", map(productSchema))
    registry.section("death_loot", ValueType.ID)
    registry.section("worldguard", schema { optional("require_flag", ValueType.TEXT) }, plugin = "WorldGuard")
    return registry
}

private val bodySchema =
    schema {
        required("type", ValueType.TEXT)
        optional("movement", ValueType.TEXT)
    }

private val needSchema =
    schema {
        optional("decay", ValueType.RATE)
        optional("diet", list(ValueType.TAG))
        optional("crowding", ValueType.DENSITY)
        optional("light", ValueType.BOOL)
    }

private val productSchema =
    schema {
        required("item", ValueType.ID)
        optional("every", ValueType.DURATION)
        optional("chance", ValueType.CHANCE)
        optional("station", ValueType.TEXT)
    }
