package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import java.util.UUID

/** Feet block of one pet. The assignment ID distinguishes a replacement at identical coordinates. */
public data class HomeAnchor(
    public val animal: UUID,
    public val owner: UUID,
    public val world: UUID,
    public val x: Int,
    public val y: Int,
    public val z: Int,
    public val region: String? = null,
    public val assignment: UUID = UUID.randomUUID(),
)

/** Owner-only operations on the local, loaded animal and player thread. Never loads chunks. */
public interface Homes {
    /** Assign or replace the home at the player's feet, optionally requiring a named protection region. */
    public fun set(
        animal: UUID,
        player: Player,
        region: String? = null,
    ): Boolean

    /** Forget an assignment, including one whose destination has disappeared. */
    public fun clear(
        animal: UUID,
        player: Player,
    ): Boolean

    /** Resolve fresh access and safety evidence. Null for an absent, unsafe or inaccessible home. */
    public fun destination(
        animal: UUID,
        actor: UUID,
    ): HomeAnchor?
}
