package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.engine.config.AnyType
import dev.roxandi.manimals.engine.config.SchemaRegistry
import dev.roxandi.manimals.engine.config.SectionType
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.manimals.engine.config.anyOf
import dev.roxandi.manimals.engine.config.choice
import dev.roxandi.manimals.engine.config.list
import dev.roxandi.manimals.engine.config.map
import dev.roxandi.manimals.engine.config.schema

// Sections that belong to modules which are not written yet: known, so they are not typos, and not checked.
private val UNCHECKED =
    listOf(
        "abilities",
        "behavior",
        "colony",
        "hybrids",
        "predator_of",
        "reproduction",
        "riding",
        "simulation",
        "skins",
        "social",
        "sterile",
        "taming",
        "worldguard",
    )

// The plugin whose tables `death_loot:` names (R-BRG-06); the provider word stays known without the plugin, so that
// a species using it gets a warning instead of an unknown word.
private const val ROSE_LOOT = "RoseLoot"
private const val ROSE_LOOT_PROVIDER = "roseloot"

private val drop =
    schema {
        required("item", ValueType.ID)
        optional("amount", ValueType.NUMBER_RANGE)
        optional("chance", ValueType.CHANCE)
        optional("causes", list(ValueType.TEXT))
    }

private val product =
    schema {
        required("item", ValueType.ID)
        optional("amount", ValueType.NUMBER_RANGE)
        optional("every", ValueType.DURATION)
        optional("tool", ValueType.ID)
        optional("cooldown", ValueType.DURATION)
        optional("station", ValueType.TEXT)
        optional("consume_tool", ValueType.BOOL)
        // TODO(Q-249): kept but not used yet: a chance per timer, the home of the bees, what the yield follows.
        optional("chance", ValueType.CHANCE)
        optional("from", ValueType.TEXT)
        optional("scales_with", ValueType.TEXT)
    }

private val geneValue = anyOf(ValueType.NUMBER, ValueType.DURATION)

private val breed: SectionType =
    schema {
        optional("name", ValueType.TEXT)
        optional("genes", map(schema { required("mean", geneValue) }))
        // Q-250: the look of the breed over the one of its species.
        optional(
            "model",
            schema {
                optional(
                    "stages",
                    map(
                        schema {
                            optional("model", ValueType.TEXT)
                            optional("item", ValueType.TEXT)
                            optional("scale", ValueType.NUMBER)
                        },
                    ),
                )
                optional("animations", map(anyOf(ValueType.TEXT, map(ValueType.TEXT))))
            },
        )
    }

private val stage =
    schema {
        optional("model", ValueType.TEXT)
        optional("item", ValueType.TEXT)
        optional("scale", ValueType.NUMBER)
        optional("duration", ValueType.DURATION)
        optional("rideable", ValueType.BOOL)
        optional("incubation", AnyType)
        optional("behavior", AnyType)
    }

// A need of a species: addons may add needs, so the names are not a choice (R-NEED-01, R-NEED-08).
// `diet` and `favorite` feed the animal (R-PRD-01, R-PRD-02); `crowding` and `light` are factors of comfort (P3-01);
// `seasons` are the multipliers of the season of RealisticSeasons (R-BRG-02).
private val needSection: SectionType =
    schema {
        optional("decay", ValueType.RATE)
        optional("low", ValueType.NUMBER)
        optional("critical", ValueType.NUMBER)
        optional("diet", list(ValueType.TAG))
        optional("favorite", ValueType.ID)
        optional("crowding", ValueType.DENSITY)
        optional("light", ValueType.BOOL)
        optional("seasons", map(ValueType.NUMBER))
    }

/** Registers the sections of a species file that the core reads. */
internal fun SchemaRegistry.registerSpecies() {
    section("name", ValueType.TEXT)
    section(
        "body",
        schema {
            required("type", ValueType.TEXT)
            required("movement", choice(*MovementClass.entries.map { it.name.lowercase() }.toTypedArray()))
            optional("remove_goals", list(ValueType.TEXT))
            optional(
                "hitbox",
                schema {
                    required("width", ValueType.NUMBER)
                    required("height", ValueType.NUMBER)
                },
            )
        },
        required = true,
    )
    section(
        "model",
        schema {
            optional("stages", map(stage))
            // `fallback` is a map, every other key names one animation.
            optional("animations", map(anyOf(ValueType.TEXT, map(ValueType.TEXT))))
        },
    )
    section("modules", list(ValueType.TEXT))
    section("tags", list(ValueType.TAG))
    registerGeneticsSections()
    registerLifeSections()
    // The mean of a character axis; addons may add axes, so the names are not a choice.
    section("personality", map(ValueType.NUMBER))
    section("needs", map(needSection))
    section(
        "cosmetic_slots",
        map(
            schema {
                optional("order", ValueType.INT)
                optional("bone", ValueType.TEXT)
                optional("bones", list(ValueType.TEXT))
                optional("max", ValueType.INT)
            },
        ),
    )
    section("max_attached", ValueType.INT)
    registerDeathSections()
    section("products", map(product))
    UNCHECKED.forEach { section(it, AnyType) }
}

// The genes, the breeds and the traits of a species (R-GEN).
private fun SchemaRegistry.registerGeneticsSections() {
    section(
        "genes",
        map(
            schema {
                optional("min", geneValue)
                optional("max", geneValue)
                optional("mutation", ValueType.NUMBER)
                optional("sd", ValueType.NUMBER)
                optional("alleles", list(ValueType.TEXT))
                optional("dominance", ValueType.TEXT)
            },
        ),
    )
    section("breeds", anyOf(list(ValueType.TEXT), map(breed)))
    // R-GEN-04: a trait and the chance of it at birth; the rest describes what it does (v0.4).
    section(
        "traits",
        map(
            schema {
                required("chance", ValueType.CHANCE)
                optional("active", ValueType.BOOL)
                optional("cost", ValueType.NUMBER)
                optional("cooldown", ValueType.DURATION)
            },
        ),
    )
}

// The stages, the growth and the aging of a species (R-LIFE-01…04).
private fun SchemaRegistry.registerLifeSections() {
    // The behavior templates of a stage, added after the ones of the species (R-BHV, P3-01).
    section(
        "stages",
        map(
            schema {
                optional(
                    "behavior",
                    schema {
                        optional("add_templates", list(ValueType.TEXT))
                    },
                )
            },
        ),
    )
    // R-LIFE-03: how feeding shortens the growth of a young animal.
    section(
        "growth",
        schema {
            optional("feed_bonus", ValueType.DURATION)
            optional("max_bonus_per_day", ValueType.DURATION)
        },
    )
    // R-LIFE-04: what the `old` stage takes away.
    section(
        "aging",
        schema {
            optional("productivity", ValueType.NUMBER)
            optional("speed", ValueType.NUMBER)
            optional("fertility", ValueType.NUMBER)
        },
    )
}

// The own loot of a species and the table of RoseLoot it may name instead (R-HLTH-05, R-BRG-06).
private fun SchemaRegistry.registerDeathSections() {
    section(
        "drops",
        schema {
            optional("entries", list(drop))
            optional("diseased_mult", ValueType.CHANCE)
        },
    )
    section("death_loot", ValueType.ID, plugin = ROSE_LOOT)
    provider(ROSE_LOOT_PROVIDER, ROSE_LOOT)
    provider("craftengine", "CraftEngine")
}

/** The schema of one file of `breeds/`. */
internal fun breedFileSchema(): SchemaRegistry =
    SchemaRegistry { false }.apply {
        section("id", ValueType.TEXT)
        breed.fields.forEach { (name, field) -> section(name, field.type, field.required) }
    }
