package dev.roxandi.manimals.modules.shared

import dev.roxandi.manimals.api.Companions
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.entity.Player
import java.util.UUID

internal class Reservation(
    var pending: Boolean = true,
    val recipient: UUID? = null,
    val incoming: UUID? = null,
) : Companions {
    override fun managed(animal: UUID) = pending

    override fun changing(id: UUID) = pending

    override fun reserved(owner: UUID) = if (pending && owner == recipient) 1 else 0

    override fun reserved(
        owner: UUID,
        animal: UUID,
    ) = reserved(owner) == 1 && incoming == animal

    override fun getOwned(owner: UUID) = error("unused")

    override fun grant(
        player: Player,
        species: NamespacedId,
        profile: String,
        key: String,
    ) = error("unused")

    override fun adopt(
        player: Player,
        animal: UUID,
        profile: String,
    ) = error("unused")

    override fun activate(
        player: Player,
        animal: UUID,
    ) = error("unused")

    override fun dismiss(
        player: Player,
        animal: UUID,
    ) = error("unused")

    override fun recall(
        player: Player,
        animal: UUID,
    ) = error("unused")

    override fun transfer(
        player: Player,
        animal: UUID,
        recipient: Player,
    ) = error("unused")
}
