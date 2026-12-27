package dev.roxandi.manimals.core.animal

import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeInstance
import org.bukkit.entity.Entity
import org.bukkit.entity.Horse
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Pig
import org.bukkit.entity.Player
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.inventory.EquipmentSlot
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.attribute.AttributeInstanceMock
import org.mockbukkit.mockbukkit.entity.EntityMock
import org.mockbukkit.mockbukkit.entity.HorseMock
import org.mockbukkit.mockbukkit.entity.PigMock
import org.mockbukkit.mockbukkit.world.WorldMock
import java.util.UUID
import java.util.function.Consumer

// MockBukkit does not implement despawning, and a test that reaches it is silently skipped, not failed.
private class HorseBody(
    server: ServerMock,
) : HorseMock(server, UUID.randomUUID()) {
    override fun getTrackedBy(): Set<Player> = emptySet()

    override fun isLeashed(): Boolean = false

    override fun canUseEquipmentSlot(slot: EquipmentSlot): Boolean = true

    private var far = true

    override fun setRemoveWhenFarAway(remove: Boolean) {
        far = remove
    }

    override fun getRemoveWhenFarAway(): Boolean = far
}

internal class PigBody(
    server: ServerMock,
    private var stored: Boolean = false,
) : PigMock(server, UUID.randomUUID()) {
    private var visible = true

    override fun setVisibleByDefault(visible: Boolean) {
        this.visible = visible
    }

    override fun isVisibleByDefault(): Boolean = visible

    override fun isValid(): Boolean = !stored && super.isValid()

    override fun spawnAt(location: Location): Boolean {
        this.location = location
        stored = false
        server.registerEntity(this)
        server.pluginManager.callEvent(CreatureSpawnEvent(this, CreatureSpawnEvent.SpawnReason.CUSTOM))
        return true
    }

    override fun isLeashed(): Boolean = false

    override fun canUseEquipmentSlot(slot: EquipmentSlot): Boolean = slot != EquipmentSlot.BODY

    private var far = true

    // A mock pig has no scale attribute.
    private val scale = AttributeInstanceMock(Attribute.SCALE, 1.0)

    override fun getAttribute(attribute: Attribute): AttributeInstance? =
        if (attribute == Attribute.SCALE) scale else super.getAttribute(attribute)

    override fun setRemoveWhenFarAway(remove: Boolean) {
        far = remove
    }

    override fun getRemoveWhenFarAway(): Boolean = far
}

/** A world that can spawn the bodies of the tests: horses and the pigs of carriers. */
internal class BodyWorld(
    private val mock: ServerMock,
) : WorldMock() {
    override fun <T : Entity> spawn(
        location: Location,
        clazz: Class<T>,
        function: Consumer<in T>?,
        reason: CreatureSpawnEvent.SpawnReason,
    ): T {
        val body: EntityMock =
            when (clazz) {
                Horse::class.java -> HorseBody(mock)
                Pig::class.java -> PigBody(mock)
                else -> return super.spawn(location, clazz, function, reason)
            }
        body.location = location
        val entity = clazz.cast(body)
        function?.accept(entity)
        mock.registerEntity(body)
        val event = CreatureSpawnEvent(body as LivingEntity, reason)
        mock.pluginManager.callEvent(event)
        if (event.isCancelled) body.remove()
        return entity
    }
}
