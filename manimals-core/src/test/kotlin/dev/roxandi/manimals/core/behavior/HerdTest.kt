package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.Herd
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class HerdTest {
    @Test
    fun `dense flocks are bounded and share a cached election`() {
        val sheep = horse("regions: { activity: { initial: idle, states: { idle: {} } } }", "tags: ['#herd']")
        BehaviorRig(mutableMapOf("species/sheep.yml" to sheep)).use { rig ->
            assertFalse(rig.load().failed)
            val bodies = List(40) { rig.spawn("sheep", x = it * 0.1) }
            var elections = 0
            rig.herd =
                object : Herd {
                    override fun leader(adults: Collection<Animal>): Animal? {
                        elections++
                        return adults.firstOrNull()
                    }

                    override fun defends(
                        animal: Animal,
                        threshold: Double,
                    ) = false
                }
            rig.run()
            val flock = checkNotNull(rig.behaviors.brain(bodies.first())?.flock)
            assertEquals(16, flock.members.size)
            assertEquals(3, elections)
            assertTrue(flock.members.all { it.flock === flock })
            rig.run(5)
            assertTrue(elections > 3)
            val first = checkNotNull(rig.behaviors.brain(bodies.first()))
            val refreshed = checkNotNull(first.flock)
            assertTrue(refreshed.tick > flock.tick)
            rig.binder.release(bodies.first())
            assertTrue(refreshed.members.all { it.flock == null && it.leader == null })
        }
    }

    @Test
    @Tag("R-HERD-01")
    fun `the leader election compares all ages at the same tick`() {
        val behavior = "regions: { activity: { initial: idle, states: { idle: {} } } }"
        val sheep = horse(behavior, "tags: ['#herd']")
        BehaviorRig(mutableMapOf("species/sheep.yml" to sheep)).use { rig ->
            assertFalse(rig.load().failed)
            rig.spawn("sheep")
            rig.spawn("sheep", x = 1.0)
            var ages = emptyList<Long>()
            rig.herd =
                object : Herd {
                    override fun leader(adults: Collection<Animal>): Animal? {
                        ages = adults.map { it.livedTicks }
                        return adults.maxByOrNull { it.livedTicks }
                    }

                    override fun defends(
                        animal: Animal,
                        threshold: Double,
                    ) = false
                }
            rig.run(6)
            assertEquals(listOf(6L, 6L), ages)
        }
    }

    @Test
    @Tag("R-HERD-03")
    fun `S-04 one sheep sees a wolf and the alarm reaches the far ram through the flock`() {
        val behavior = """
            regions:
              activity:
                initial: idle
                states:
                  idle: {}
                  flee: {}
                  defend: {}
                interrupts:
                  - on: danger -> flee
                    priority: 90
                  - on: signal{name=danger, defend=true} -> defend
                    priority: 95
                  - on: signal:danger -> flee
                    priority: 90
            triggers:
              - on: sense{tag=#predator, r=4}
                do: ["sound{s=alarm}"]
        """
        val files =
            mutableMapOf(
                "species/sheep.yml" to horse(behavior, "tags: ['#herd']"),
                "species/wolf.yml" to horse(behavior, "predator_of: [sheep]"),
            )
        BehaviorRig(files, config = "herd: { radius: 7, defend_bravery: 0.6 }").use { rig ->
            val report = rig.load()
            assertFalse(report.failed, report.diagnostics.toString())
            val sheep = (0..4).map { rig.spawn("sheep", it * 6.0) }
            val ram = checkNotNull(rig.behaviors.brain(sheep.last()))
            rig.herd =
                object : Herd {
                    override fun leader(adults: Collection<Animal>) = adults.find { it.id == ram.animal.id }

                    override fun defends(
                        animal: Animal,
                        threshold: Double,
                    ) = animal.id == ram.animal.id && threshold == 0.6
                }
            val alone = rig.spawn("sheep", 32.0)
            val wolf = rig.spawn("wolf", -2.0)
            rig.run(12)
            assertEquals(List(4) { "activity/flee" } + "activity/defend", sheep.map { rig.state(it) })
            assertEquals("activity/idle", rig.state(alone))
            assertEquals(wolf, ram.threat?.entity)
            assertEquals(ram.body, rig.behaviors.brain(sheep.first())?.leader)
            val hunter = checkNotNull(rig.behaviors.brain(wolf))
            assertTrue(checkNotNull(hunter.world).neighbors.any { it.matches("#prey") })
            val targets = Targeters({ rig.behaviors.brain(it)?.species }, hunter.settings)
            assertTrue(targets.find(hunter, "prey", mapOf("r" to 1), 0).isEmpty())
            assertEquals(sheep.first(), targets.find(hunter, "prey", mapOf("r" to 3), 0).single().entity)
        }
    }
}
