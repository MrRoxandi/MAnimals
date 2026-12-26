@file:Suppress("TooManyFunctions")

package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.core.content.registerAnimalProfiles
import dev.roxandi.manimals.core.population.registerPopulations
import dev.roxandi.quill.core.SchemaRegistry
import dev.roxandi.quill.core.SchemaScope
import dev.roxandi.quill.core.SchemaType

// Sections that belong to modules which are not written yet: known, so they are not typos, and not checked.
private val UNCHECKED =
    listOf(
        "abilities",
        "behavior",
        "colony",
        "simulation",
        "social",
        "taming",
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
        key("controller", text())
        key("variants", map(variant()))
        key("roles", map(text()))
        // Q-250: the look of the breed over the one of its species.
        key("model") {
            key("stages", map(stage()))
            key("animations", map(anyOf(text(), map(text()))))
        }
    }

private fun SchemaScope.variant(): SchemaType =
    section {
        key("name", text())
        key("weight", decimal())
        key("gene", text())
        key("stages", map(stage()))
        appearance()
    }

private fun SchemaScope.appearance() {
    key("textures", text())
    key("roles", map(text()))
    key("fallback", map(text()))
    key("model", text())
    key("item", text())
    key("scale", decimal())
}

private fun SchemaScope.stage(): SchemaType =
    section {
        appearance()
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

private fun SchemaRegistry.registerCosmetics() {
    schema("cosmetics") {
        key("items", anyOf(list(text()), map(any())))
        key("slot", text(), required = true)
        key("render", map(any()), required = true)
        key("variants", map(any()))
        key("fit", map(any()))
        key("fits", map(any()))
        key("hides", list(text()))
        key("enables", list(text()))
        key("conflicts", list(text()))
        key("requires") { key("stage", text()) }
        key("stats") { key("armor", decimal()) }
        key("sounds", map(text()))
        key("animations", map(text()))
    }
}

/** Registers the sections of a species file that the core reads. */
internal fun SchemaRegistry.registerSpecies() {
    registerPopulations()
    registerAnimalProfiles()
    registerCosmetics()
    registerProfiles()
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
            key("profile", text())
            key("stages", map(stage()))
            key("animations", map(anyOf(text(), map(text()))))
        }
        key("modules", list(text()))
        key("tags", list(tag()))
        key("predator_of", list(text()))
        registerGeneticsSections()
        registerLifeSections()
        registerReproductionSections()
        key("diseases", map(disease()))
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
        registerSkins()
        registerRiding()
        key("worldguard") {
            key("dismount_on_damage", bool())
            key("require_flag", text())
        }
        registerDeathSections()
        key("products", map(product()))
        UNCHECKED.forEach { key(it, any()) }
    }
}

private fun SchemaScope.registerSkins() {
    key("skins") {
        key("default", text())
        key("owner_bound", bool())
        key(
            "available",
            anyOf(
                list(text()),
                map(
                    section {
                        key("name", text())
                        appearance()
                        key("breeds", list(text()))
                        key("stages", map(stage()))
                        key("cosmetics", map(any()))
                    },
                ),
            ),
        )
        key(
            "rare",
            map(
                section {
                    key("gene", text())
                    key("chance", decimal())
                },
            ),
        )
    }
}

private fun SchemaScope.registerRiding() {
    key("riding") {
        key("controllers", map(text()))
        key("input", map(text()))
        key("gaits", map(decimal()))
        key("requires", anyOf(text(), list(text())))
        key("min_trust", decimal())
        key("seats", list(text()))
        key("flight") {
            key("max_height", int())
            key("stamina_drain", rate())
            key("glide", bool())
            key("dive", bool())
        }
    }
}

private fun SchemaScope.registerReproductionSections() {
    key("sterile", bool())
    key("hybrids", map(text()))
    key("reproduction") {
        key("type", choice("live", "eggs"), required = true)
        key("min_hunger", decimal())
        key(
            "gestation",
            anyOf(
                duration(),
                section {
                    key("duration", duration(), required = true)
                    key("hunger_mult", decimal())
                },
            ),
        )
        key(
            "cooldown",
            anyOf(
                duration(),
                section {
                    key("female", duration())
                    key("male", duration())
                },
            ),
        )
        key("seasons", list(text()))
        key("clutch", int())
        key("pairing_item", id())
        key("castration_item", id())
        key("pairing_radius", decimal())
        key("inbreeding_penalty", decimal())
        key("incubation") {
            key("duration", duration())
            key("days", int())
            key("cold_limit", duration())
            key("needs_warmth", bool())
            key("warmth", list(id()))
            key("egg", id())
        }
        key("imprinting") {
            key("radius", decimal())
            key("trust", decimal())
        }
    }
}

private fun SchemaScope.disease(): SchemaType =
    section {
        key("daily_risk", chance())
        key("immunity", chance())
        key("immunity_penalty", decimal())
        key("risk") {
            key("crowd_radius", decimal())
            key("crowd_limit", int())
            key("crowding", decimal())
            key("dirty_above", chance())
            key("dirt", decimal())
            key("hungry_below", decimal())
            key("hunger", decimal())
            key("seasons", map(decimal()))
        }
        key("contagion") {
            key("interval", duration(), required = true)
            key("radius", decimal(), required = true)
            key("chance", chance(), required = true)
        }
        key("symptoms") {
            key("interval", duration(), required = true)
            key("damage", decimal(), required = true)
        }
        key("cure") {
            key("item", id(), required = true)
            key("chance", chance())
            key("vet_mult", decimal())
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
    key("variants", map(variant()))
    key(
        "traits",
        map(
            section {
                key("chance", chance(), required = true)
                key("active", bool())
                key("controller", text())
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
        key("death_window", duration())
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
        schema("variant") {
            key("id", text())
            (variant() as dev.roxandi.quill.core.SectionOf).fields.forEach { (name, field) -> key(name, field.type) }
        }
        schema("breed") {
            key("id", text())
            val body = breed()
            (body as dev.roxandi.quill.core.SectionOf).fields.forEach { (name, field) ->
                key(name, field.type, required = field.required, default = field.default)
            }
        }
    }
