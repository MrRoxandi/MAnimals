package dev.roxandi.manimals.adapter.zmenu

import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.io.IOException

/** The zMenu side of the card; the test replaces it with a recorder. */
public interface CardMenu {
    /** Loads [yaml] as the card of the plugin; false when zMenu did not take it. */
    fun install(yaml: String): Boolean

    /** Opens the card of [player]. */
    fun open(player: Player)

    /** Takes the card of the plugin away. */
    fun uninstall()
}
