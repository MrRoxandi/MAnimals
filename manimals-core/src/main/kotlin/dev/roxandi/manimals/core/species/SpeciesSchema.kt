package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.quill.core.SchemaRegistry
import dev.roxandi.quill.core.SchemaScope
import dev.roxandi.quill.core.SchemaType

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

// The plugin whose tables `death_loot:` names (R-BRG-06); the provider word stays known without the plugin.
private const val ROSE_LOOT = "RoseLoot"

private fun SchemaScope.drop(): SchemaType =
    section {
        key("item", id(), required = true)
        key("amount", numberRange())
        key("chance", chance())
        key("causes", list(text()))
    }

private fun SchemaScope.product(): SchemaType =
    section {
        key("item", id(), required = true)
        key("amount", numberRange())
        key("every", duration())
        key("tool", id())
        key("cooldown", duration())
        key("station", text())
        key("consume_tool", bool())
        // TODO(Q-249): kept but not used yet: a chance per timer, the home of the bees, what the yield follows.
        key("chance", chance())
        key("from", text())
        key("scales_with", text())
    }

private fun SchemaScope.geneValue(): SchemaType = anyOf(decimal(), duration())

private fun SchemaScope.breed(): SchemaType =
    section {
        key("name", text())
        key("genes", map(section { key("mean", geneValue(), required = true) }))
        // Q-250: the look of the breed over the one of its species.
        key("model") {
            key(
                "stages",
                map(
                    section {
                        key("model", text())
                        key("item", text())
                        key("scale", decimal())
                    },
                ),
            )
            key("animations", map(anyOf(text(), map(text()))))
        }
    }

private fun SchemaScope.stage(): SchemaType =
    section {
        key("model", text())
        key("item", text())
        key("scale", decimal())
        key("duration", duration())
        key("rideable", bool())
        key("incubation", any())
        key("behavior", any())
    }

private fun SchemaScope.need(): SchemaType =
    section {
        key("decay", rate())
        key("low", decimal())
        key("critical", decimal())
        key("diet", list(tag()))
        key("favorite", id())
        key("crowding", ratio())
        key("light", bool())
        key("seasons", map(decimal()))
    }

/** Registers the sections of a species file that the core reads. */
internal fun SchemaRegistry.registerSpecies() {
    schema("species") {
        key("name", text())
        key("body", required = true) {
            key("type", text(), required = true)
            key("movement", choice(*MovementClass.entries.map { it.name.lowercase() }.toTypedArray()), required = true)
            key("remove_goals", list(text()))
            key("hitbox") {
                key("width", decimal(), required = true)
                key("height", decimal(), required = true)
            }
        }
        key("model") {
            key("stages", map(stage()))
            key("animations", map(anyOf(text(), map(text()))))
        }
        key("modules", list(text()))
        key("tags", list(tag()))
        registerGeneticsSections()
        registerLifeSections()
        key("personality", map(decimal()))
        key("needs", map(need()))
        key(
            "cosmetic_slots",
            map(
                section {
                    key("order", int())
                    key("bone", text())
                    key("bones", list(text()))
                    key("max", int())
                },
            ),
        )
        key("max_attached", decimal())
        registerDeathSections()
        key("products", map(product()))
        UNCHECKED.forEach { key(it, any()) }
    }
}

private fun SchemaScope.registerGeneticsSections() {
    key(
        "genes",
        map(
            section {
                key("min", geneValue())
                key("max", geneValue())
                key("mutation", decimal())
                key("sd", decimal())
                key("alleles", list(text()))
                key("dominance", text())
            },
        ),
    )
    key("breeds", anyOf(list(text()), map(breed())))
    key(
        "traits",
        map(
            section {
                key("chance", chance(), required = true)
                key("active", bool())
                key("cost", decimal())
                key("cooldown", duration())
            },
        ),
    )
}

private fun SchemaScope.registerLifeSections() {
    key(
        "stages",
        map(
            section {
                key("behavior") {
                    key("add_templates", list(text()))
                }
            },
        ),
    )
    key("growth") {
        key("feed_bonus", duration())
        key("max_bonus_per_day", duration())
    }
    key("aging") {
        key("productivity", decimal())
        key("speed", decimal())
        key("fertility", decimal())
    }
}

private fun SchemaScope.registerDeathSections() {
    key("drops") {
        key("entries", list(drop()))
        key("diseased_mult", chance())
    }
    key("death_loot", id(), requiresFeature = ROSE_LOOT)
}

/** The schema of one file of `breeds/`. */
internal fun breedFileSchema(): SchemaRegistry =
    SchemaRegistry(hasFeature = { false }).apply {
        schema("breed") {
            key("id", text())
            val body = breed()
            (body as dev.roxandi.quill.core.SectionOf).fields.forEach { (name, field) ->
                key(name, field.type, required = field.required, default = field.default)
            }
        }
    }
