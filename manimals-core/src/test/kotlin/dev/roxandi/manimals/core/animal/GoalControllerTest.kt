package dev.roxandi.manimals.core.animal

import com.destroystokyo.paper.entity.ai.Goal
import com.destroystokyo.paper.entity.ai.GoalKey
import com.destroystokyo.paper.entity.ai.GoalType
import com.destroystokyo.paper.entity.ai.MobGoals
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.entity.Mob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.EnumSet

private class FakeGoal(
    private val name: NamespacedKey,
) : Goal<Mob> {
    override fun shouldActivate(): Boolean = false

    override fun getKey(): GoalKey<Mob> = GoalKey.of(Mob::class.java, name)

    override fun getTypes(): EnumSet<GoalType> = EnumSet.noneOf(GoalType::class.java)
}

private inline fun <reified T> proxy(crossinline answer: (String, Array<Any?>?) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        answer(method.name, args)
    } as T

class GoalControllerTest {
    @Test
    @Tag("R-SPC-04")
    fun `only the listed goals are taken away`() {
        val goals =
            mutableListOf(
                FakeGoal(NamespacedKey.minecraft("panic")),
                FakeGoal(NamespacedKey.minecraft("float")),
                FakeGoal(NamespacedKey.minecraft("breed")),
                FakeGoal(NamespacedKey("truffles", "panic")),
            )
        val api =
            proxy<MobGoals> { method, args ->
                when (method) {
                    "getAllGoals" -> goals.toList()
                    "removeGoal" -> goals.remove(args?.get(1)).let { null }
                    else -> error("unexpected call of $method")
                }
            }
        val mob = proxy<Mob> { method, _ -> error("unexpected call of $method") }

        PaperGoalController {
            api
        }.remove(mob, setOf(NamespacedId.of("minecraft", "panic"), NamespacedId.of("minecraft", "breed")))

        assertEquals(listOf("minecraft:float", "truffles:panic"), goals.map { it.key.namespacedKey.toString() })
    }
}
