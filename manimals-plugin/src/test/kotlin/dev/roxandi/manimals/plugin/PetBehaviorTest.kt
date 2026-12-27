package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.testkit.SimWorld
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

@Tag("R-TAME-06")
class PetBehaviorTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private fun horse(): Pair<SimWorld, SimWorld.SimAnimal> {
        MockBukkit.mock()
        val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
        installExamples(plugin.dataFolder)
        plugin.core.reload()
        val snapshot = checkNotNull(plugin.core.snapshot())
        val world = SimWorld(seed = 3)
        val values =
            mapOf<String, Any?>(
                "need(hunger)" to 0.0,
                "need(thirst)" to 0.0,
                "need(energy)" to 0.3,
                "night" to false,
                "sheltered" to true,
                "ridden" to false,
                "bravery" to 0.4,
                "sociability" to 0.8,
                "curiosity" to 0.5,
            )
        return world to world.add("horse", checkNotNull(snapshot.behaviors[NamespacedId.of("horse")]), values)
    }

    private fun command(
        world: SimWorld,
        name: String,
    ) {
        world.send("horse", BehaviorEvent("command", mapOf("name" to name)))
        world.tick()
    }

    @Test
    fun `each command puts the horse into its state`() {
        val (world, horse) = horse()
        listOf("follow" to "follow_owner", "stay" to "stay", "sit" to "sit", "home" to "go_home", "guard" to "guard")
            .forEach { (name, state) ->
                command(world, name)
                assertEquals("activity/$state", horse.runtime.activePath("activity"), name)
            }
    }

    @Test
    fun `a leave and join in the same decision end a follow command`() {
        val (world, horse) = horse()
        command(world, "follow")
        world.send("horse", BehaviorEvent("owner_leave"))
        world.send("horse", BehaviorEvent("owner_join"))
        world.tick()
        assertEquals("activity/stay", horse.runtime.activePath("activity"))
        command(world, "follow")
        assertEquals("activity/follow_owner", horse.runtime.activePath("activity"))
    }

    @Test
    fun `lost owner stops follow and a join does not restart it`() {
        val (world, horse) = horse()
        command(world, "follow")
        world.send("horse", BehaviorEvent("owner_unreachable"))
        world.send("horse", BehaviorEvent("goal_failed"))
        world.tick()
        assertEquals("activity/stay", horse.runtime.activePath("activity"))
        world.send("horse", BehaviorEvent("owner_join"))
        world.tick()
        assertEquals("activity/stay", horse.runtime.activePath("activity"))
    }

    @Test
    fun `S-13 the owner comes online and the horse is excited`() {
        val (world, horse) = horse()
        world.send("horse", BehaviorEvent("owner_join"))
        world.tick()
        assertEquals(0.5, horse.values["emotion(excitement)"])
    }
}
