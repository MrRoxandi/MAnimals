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
        "death_loot",
        "drops",
        "hybrids",
        "predator_of",
        "products",
        "reproduction",
        "riding",
        "simulation",
        "skins",
        "social",
        "sterile",
        "taming",
        "traits",
        "worldguard",
    )

private val geneValue = anyOf(ValueType.NUMBER, ValueType.DURATION)

private val breed: SectionType =
    schema {
        optional("name", ValueType.TEXT)
        optional("genes", map(schema { required("mean", geneValue) }))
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
// `diet` and `favorite` feed the animal (R-PRD-01, R-PRD-02); `crowding` and `light` are factors of comfort (P3-01).
private val needSection: SectionType =
    schema {
        optional("decay", ValueType.RATE)
        optional("low", ValueType.NUMBER)
        optional("critical", ValueType.NUMBER)
        optional("diet", list(ValueType.TAG))
        optional("favorite", ValueType.ID)
        optional("crowding", ValueType.DENSITY)
        optional("light", ValueType.BOOL)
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
    section(
        "genes",
        map(
            schema {
                optional("min", geneValue)
                optional("max", geneValue)
                optional("mutation", ValueType.NUMBER)
                optional("alleles", list(ValueType.TEXT))
                optional("dominance", ValueType.TEXT)
            },
        ),
    )
    section("breeds", anyOf(list(ValueType.TEXT), map(breed)))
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
    UNCHECKED.forEach { section(it, AnyType) }
}

/** The schema of one file of `breeds/`. */
internal fun breedFileSchema(): SchemaRegistry =
    SchemaRegistry { false }.apply {
        section("id", ValueType.TEXT)
        breed.fields.forEach { (name, field) -> section(name, field.type, field.required) }
    }
