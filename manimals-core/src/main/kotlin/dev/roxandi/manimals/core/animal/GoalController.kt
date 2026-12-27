package dev.roxandi.manimals.core.animal

import com.destroystokyo.paper.entity.ai.MobGoals
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.entity.Mob

/** The vanilla AI goals of a body. */
public fun interface GoalController {
    /** Takes the goals named in [goals], such as `minecraft:panic`, away from [mob]; every other goal stays. */
    public fun remove(
        mob: Mob,
        goals: Set<NamespacedId>,
    )
}

// Paper conversions are serialized. A listener can redraw the same mob before final approval.
internal class ConversionGoals(
    private val controller: GoalController,
) {
    private var converting: Mob? = null
    private var deferred: Set<NamespacedId>? = null

    fun remove(
        body: Mob,
        goals: Set<NamespacedId>,
    ) {
        if (body === converting) deferred = goals else controller.remove(body, goals)
    }

    fun confirm(
        native: Mob?,
        approve: () -> Boolean,
    ): Boolean {
        if (native == null) return approve()
        converting = native
        try {
            val approved = approve()
            if (approved) deferred?.let { controller.remove(native, it) }
            return approved
        } finally {
            converting = null
            deferred = null
        }
    }
}

/** [GoalController] on the Mob Goals API of Paper. Mobs with a brain, such as goats, have no goals to take away. */
public class PaperGoalController(
    private val mobGoals: () -> MobGoals,
) : GoalController {
    public override fun remove(
        mob: Mob,
        goals: Set<NamespacedId>,
    ) {
        val api = mobGoals()
        api
            .getAllGoals(mob)
            .filter { NamespacedId.parse(it.key.namespacedKey.toString()) in goals }
            .forEach { api.removeGoal(mob, it) }
    }
}
