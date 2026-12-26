package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.core.content.ModuleFiles
import org.bukkit.entity.Mob
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.entity.LivingEntityMock
import java.nio.file.Files
import java.nio.file.Path

private val HERD =
    horse(
        """
        regions:
          activity:
            initial: idle
            states:
              idle:
                animation: idle
                transitions:
                  - on: damaged{by=player} -> flee
                    do:
                      - signal{name=danger} @herd{r=8}
                      - sound{s=angry}
                  - on: signal:danger -> alarmed
              flee:
                animation: run
                goal: flee{speed=1.5}
              alarmed:
                goal: wander
        """,
    )

class BehaviorRunTest {
    private var rig: BehaviorRig? = null

    private fun rig(
        species: String,
        config: String? = null,
    ): BehaviorRig =
        BehaviorRig(mutableMapOf("species/horse.yml" to species), config).also {
            rig = it
            val report = it.load()
            assertTrue(!report.failed, report.diagnostics.toString())
        }

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun BehaviorRig.hit(body: Mob) {
        val player = mock.addPlayer()
        player.teleport(body.location.add(1.0, 0.0, 0.0))
        (body as LivingEntityMock).simulateDamage(2.0, player)
    }

    @Test
    fun `disabled emotions and herd cannot be activated by behaviors`(
        @TempDir root: Path,
    ) {
        val directory = Files.createDirectory(root.resolve("modules"))
        for (name in listOf("emotions", "herd")) Files.writeString(directory.resolve("$name.yaml"), "enabled: false")
        val test = BehaviorRig(mutableMapOf("species/horse.yml" to HERD), moduleFiles = ModuleFiles(root) {})
        rig = test
        assertTrue(!test.load().failed)
        val hurt = test.spawn("horse")
        val near = test.spawn("horse", x = 6.0)
        test.run()
        val brain = checkNotNull(test.behaviors.brain(hurt))
        brain.addEmotion("fear", 0.9, test.clock.tick)
        test.hit(hurt)
        test.run(12)
        assertEquals("activity/flee", test.state(hurt))
        assertEquals("activity/idle", test.state(near))
        assertTrue(brain.animal.emotions.isEmpty())
    }

    @Test
    fun `a herd alarm skips a nearby companion of the same species without herd`() {
        val rig = rig(HERD)
        val hurt = rig.spawn("horse")
        val member = rig.spawn("horse", x = 6.0)
        val companion = rig.spawn("horse", x = 3.0)
        assertTrue(!rig.reload(mapOf("profiles/pet.yml" to "capabilities: {behavior: true}")).failed)
        assertTrue(rig.binder.policies.change(checkNotNull(rig.binder.get(companion)), "pet"))
        rig.run()
        rig.hit(hurt)
        rig.run(12)
        assertEquals("activity/alarmed", rig.state(member))
        assertEquals("activity/idle", rig.state(companion))
    }

    @Test
    @Tag("R-BHV-08")
    fun `a hit moves the state machine, makes a sound and warns the herd in the radius`() {
        val rig = rig(HERD)
        val hurt = rig.spawn("horse")
        val near = rig.spawn("horse", x = 6.0)
        val far = rig.spawn("horse", x = 12.0)
        rig.run()

        rig.hit(hurt)
        rig.run(12)

        assertEquals("activity/flee", rig.state(hurt))
        assertEquals("activity/alarmed", rig.state(near))
        assertEquals("activity/idle", rig.state(far))
        assertTrue("sound angry 1.0 1.0" in rig.effects.done)
    }

    @Test
    fun `the world is changed only on the thread of an entity or a region`() {
        val rig = rig(HERD)
        val hurt = rig.spawn("horse")
        rig.spawn("horse", x = 3.0)
        rig.run()
        rig.hit(hurt)

        rig.run(20)

        assertTrue(rig.effects.done.isNotEmpty())
        assertEquals(emptySet<Context>(), rig.effects.contexts - setOf(Context.ENTITY, Context.REGION, Context.SERVER))
        assertTrue(Context.ASYNC !in rig.effects.contexts)
    }

    @Test
    fun `the goal of a state runs as an AI goal and leaves with the state`() {
        val rig = rig(HERD)
        rig.world.loadChunk(-1, 0)
        val hurt = rig.spawn("horse")
        rig.run()
        rig.hit(hurt)
        rig.run(6)
        rig.effects.done.clear()

        rig.effects.tickGoals()

        assertEquals(1, rig.effects.done.size)
        assertTrue(
            rig.effects.done
                .single()
                .startsWith("walk"),
            rig.effects.done.toString(),
        )
        rig.binder.release(hurt)
        assertTrue(rig.effects.driven.isEmpty())
    }

    @Test
    @Tag("R-BHV-21")
    fun `the state of the behavior is saved with the animal and goes on after a load`() {
        val rig = rig(HERD)
        val body = rig.spawn("horse")
        rig.run()
        rig.hit(body)
        rig.run(6)

        rig.binder.release(body)
        rig.binder.bind(body)

        assertEquals("activity/flee", rig.state(body))
    }

    @Test
    fun `spawn is raised for a new animal and load for a saved one`() {
        val rig =
            rig(
                horse(
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            transitions:
                              - on: spawn -> born
                              - on: load -> back
                          born:
                            transitions:
                              - on: load -> back
                          back: {}
                    """,
                ),
            )
        val body = rig.spawn("horse")
        rig.run()
        assertEquals("activity/born", rig.state(body))

        rig.binder.release(body)
        rig.binder.bind(body)
        rig.run()

        assertEquals("activity/back", rig.state(body))
    }

    @Test
    fun `new content keeps the state and a species without behavior drops it`() {
        val rig = rig(HERD)
        val body = rig.spawn("horse")
        rig.run()
        rig.hit(body)
        rig.run(6)

        rig.reload(mapOf("species/horse.yml" to HERD.replace("speed=1.5", "speed=2")))
        assertEquals("activity/flee", rig.state(body))

        rig.reload(mapOf("species/horse.yml" to "body: { type: HORSE, movement: ground }"))
        assertEquals(null, rig.behaviors.brain(body))
        assertTrue(rig.effects.driven.isEmpty())
    }

    @Test
    fun `the pose of the state reaches the model and exit animations hold the transition`() {
        val rig =
            rig(
                horse(
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            animation: idle
                            exit_anim: down
                            transitions:
                              - on: damaged -> walk
                          walk:
                            animation: walk
                    """,
                    "model: { stages: { adult: { model: test_quadruped } }, animations: { lie_down: down } }",
                ),
            )
        val body = rig.spawn("horse")
        rig.run()
        rig.binder.animate()
        rig.models.journal.clear()
        rig.hit(body)

        rig.run(6)

        assertEquals(listOf("play test_quadruped lie_down ONCE"), rig.models.journal)
        // The wait is saved as the state it goes to.
        assertEquals("activity/walk", rig.state(body))
        rig.run(25)
        rig.clock.advanceTicks(1)
        rig.binder.animate()
        assertEquals("activity/walk", rig.state(body))
        assertEquals("play test_quadruped walk LOOP", rig.models.journal.last())
    }
}
