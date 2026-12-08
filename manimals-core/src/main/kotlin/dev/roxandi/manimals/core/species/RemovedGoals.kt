package dev.roxandi.manimals.core.species

import com.destroystokyo.paper.entity.ai.GoalKey
import com.destroystokyo.paper.entity.ai.VanillaGoal
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.ScalarNode

private const val MINECRAFT = "minecraft"

// TODO(Q-86): which goals conflict, and the key a species replaces them with.

/**
 * The goals taken away when a species does not list its own: the ones that wander, panic, breed, look for food or
 * follow food. A species replaces the whole list with `body.remove_goals`.
 */
internal val DEFAULT_REMOVED_GOALS: Set<NamespacedId> =
    listOf(
        // Wandering.
        "random_stroll",
        "water_avoiding_random_stroll",
        "water_avoiding_random_flying",
        "random_swimming",
        "random_float_around",
        "fish_swim",
        "squid_random_movement",
        "bee_wander",
        "parrot_wander",
        "turtle_random_stroll",
        "turtle_travel",
        "stroll_through_village",
        "fox_stroll_through_village",
        // Panic.
        "panic",
        "tamable_animal_panic",
        "horse_mount_panic",
        "rabbit_panic",
        "fox_panic",
        "panda_panic",
        "turtle_panic",
        // Breeding.
        "breed",
        "fox_breed",
        "panda_breed",
        "turtle_breed",
        // Looking for food.
        "eat_block",
        "rabbit_raid_garden",
        "fox_eat_berries",
        "fox_search_for_items",
        "bee_go_to_known_flower",
        "bee_pollinate",
        // Following food.
        "tempt",
        "tempt_for_non_pathfinders",
        "cat_tempt",
        "ocelot_tempt",
    ).map { NamespacedId.of(MINECRAFT, it) }.toSet()

/** Every vanilla goal this server knows. */
internal val VANILLA_GOALS: Set<NamespacedId> by lazy {
    VanillaGoal::class.java.fields
        .mapNotNull { (it.get(null) as? GoalKey<*>)?.namespacedKey }
        .mapNotNull { NamespacedId.parse(it.toString()) }
        .toSet()
}

/** The goals of `body.remove_goals`, or the default ones without the key. */
internal fun removedGoals(
    goals: ListNode?,
    diagnostics: MutableList<Diagnostic>,
): Set<NamespacedId> {
    if (goals == null) return DEFAULT_REMOVED_GOALS
    return goals.items
        .mapNotNull { node ->
            val text = (node as ScalarNode).value
            val id = NamespacedId.parse(if (':' in text) text else "$MINECRAFT:$text")
            // Goals of other plugins cannot be known here.
            if (id == null || (id.namespace == MINECRAFT && id !in VANILLA_GOALS)) {
                val message = "not a vanilla goal such as random_stroll"
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
            }
            id
        }.toSet()
}
