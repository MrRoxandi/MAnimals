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
