package dev.roxandi.manimals.modules.riding

import dev.roxandi.manimals.api.RideInput
import org.bukkit.Input
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType

internal object InputMapper {
    private val keys = listOf("gallop", "jump").associateWith { NamespacedKey("manimals", "ride_$it") }
    private val supported = setOf("SPRINT", "JUMP", "FORWARD", "BACKWARD", "LEFT", "RIGHT", "SNEAK")

    fun layout(
        player: Player,
        gallop: String?,
        jump: String?,
    ) {
        val layout = mapOf("gallop" to gallop, "jump" to jump)
        require(layout.values.filterNotNull().all { it in supported })
        layout.forEach { (action, value) ->
            val key = keys.getValue(action)
            val data = player.persistentDataContainer
            if (value == null) data.remove(key) else data.set(key, PersistentDataType.STRING, value)
        }
    }

    fun map(
        player: Player,
        input: Input,
        layout: Map<String, String>,
    ): RideInput {
        fun key(
            action: String,
            default: String,
        ) = player.persistentDataContainer.get(keys.getValue(action), PersistentDataType.STRING) ?: layout[action]
            ?: default

        return RideInput(
            axis(input.isForward, input.isBackward),
            axis(input.isLeft, input.isRight),
            input.pressed(key("jump", "JUMP")),
            input.pressed(key("gallop", "SPRINT")),
        )
    }

    private fun Input.pressed(name: String) =
        when (name) {
            "SPRINT" -> isSprint
            "JUMP" -> isJump
            "SNEAK" -> isSneak
            "FORWARD" -> isForward
            "BACKWARD" -> isBackward
            "LEFT" -> isLeft
            "RIGHT" -> isRight
            else -> false
        }

    private fun axis(
        positive: Boolean,
        negative: Boolean,
    ) = (if (positive) 1.0 else 0.0) - (if (negative) 1.0 else 0.0)
}
