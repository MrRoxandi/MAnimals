package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import io.mockk.every
import io.mockk.mockk
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What every mechanic has to do: [line] loads and leaves [done] in the world, [broken] does not load or is warned
 * about.
 */
private class Contract(
    val line: String,
    val done: String?,
    val broken: String,
)

private const val MODEL = "model: { stages: { adult: { model: test_quadruped } } }"

private val CONTRACTS =
    mapOf(
        "animation" to Contract("animation{name=lie_down}", "play test_quadruped lie_down ONCE", "animation{}"),
        "sound" to Contract("sound{s=moo, volume=0.5}", "sound moo 0.5 1.0", "sound{s=moo, volume=loud}"),
        "particles" to Contract("particles{p=heart, count=3}", "particles heart 3", "particles{count=3}"),
        "emote" to Contract("emote{icon=!, time=2s}", "emote ! 40", "emote{icon=!, time=soon}"),
        "tint" to Contract("tint{color=#ff0000, bone=body}", "tint test_quadruped body 16711680", "tint{}"),
        "bone_visible" to
            Contract(
                "bone_visible{bone=body, visible=false}",
                "visible test_quadruped body false",
                "bone_visible{bone=body, visible=maybe}",
            ),
        "goal" to Contract("goal{name=move_to, target=players}", "walk 3 0 1.0", "goal{}"),
        "move_to" to Contract("move_to{speed=2} @players", "walk 3 0 2.0", "move_to{speed=fast}"),
        "look_at" to Contract("look_at @players", "look 3 0", "look_at{r=far}"),
        "follow" to Contract("follow{distance=1} @players", "walk 3 0 1.0", "follow{distance=x}"),
        "flee" to Contract("flee @players", "walk -8 0 1.0", "flee{r=x}"),
        "stop" to Contract("stop", "halt", "stop{r=x}"),
        "eat" to Contract("eat{r=3}", "halt", "eat{r=x}"),
        "jump" to Contract("jump{power=1}", "push 0.0 1.0 0.0", "jump{power=high}"),
        "leap" to Contract("leap{power=2} @players", "push 2.0 0.4 0.0", "leap{power=high}"),
        "emotion" to Contract("emotion{type=fear, add=0.4}", null, "emotion{add=1}"),
        "need" to Contract("need{type=hunger, add=1}", null, "need{add=1}"),
        "signal" to Contract("signal{name=danger} @herd", "sound heard 1.0 1.0", "signal{} @herd"),
        "message" to Contract("message{text=hi} @players", "message Player0 hi", "message @players"),
        "actionbar" to Contract("actionbar{text=hi} @players", "actionbar Player0 hi", "actionbar @players"),
        "command" to Contract("command{cmd=say hi}", "command say hi", "command{}"),
        "throw_rider" to Contract("throw_rider{chance=100%}", null, "throw_rider{chance=lots}"),
    )

private fun species(line: String) =
    horse(
        """
        regions:
          activity:
            initial: idle
            states:
              idle: { after: 1h -> idle }
        triggers:
          - { on: petted, do: [ "$line" ] }
          - { on: signal:danger, do: [ "sound{s=heard}" ] }
        """,
        MODEL,
    )

class MechanicsContractTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    @Test
    fun `queued console effects expire on profile change reload and freeze`() {
        val files =
            mutableMapOf(
                "species/horse.yml" to species("command{cmd=say hi}"),
                "profiles/farm.yml" to "capabilities: {behavior: true}\npolicies: {forage: full}",
                "profiles/city.yml" to "capabilities: {behavior: true}\npolicies: {forage: visual-forage}",
            )
        BehaviorRig(files).use { rig ->
            assertTrue(!rig.load().failed)
            val body = rig.spawn("horse")
            val queued = ArrayDeque<() -> Unit>()
            rig.threads.global = queued::addLast
            val commands = mutableListOf<String>()
            val plugin = mockk<Plugin>(relaxed = true)
            every { plugin.server.dispatchCommand(any(), capture(commands)) } returns true
            rig.effects.console = PaperEffects(plugin, rig.threads)

            fun change(id: String) = assertTrue(rig.binder.policies.change(checkNotNull(rig.binder.get(body)), id))

            fun queue() {
                rig.behaviors.raise(body, BehaviorEvent("petted"))
                rig.run()
                assertEquals(1, queued.size)
            }
            change("farm")
            queue()
            queued.removeFirst()()
            assertEquals(listOf("say hi"), commands)
            queue()
            change("city")
            queued.removeFirst()()
            change("farm")
            queue()
            // A snapshot can be published before the animal's region applies the reload.
            assertTrue(!rig.load().failed)
            queued.removeFirst()()
            rig.binder.refresh()
            queue()
            assertTrue(!rig.reload(emptyMap()).failed)
            queued.removeFirst()()
            queue()
            files.remove("profiles/farm.yml")
            assertTrue(!rig.reload(emptyMap()).failed)
            queued.removeFirst()()
            assertEquals(listOf("say hi"), commands)
        }
    }

    @Test
    fun `a leap with no matching players does not fall back to a forward leap`() {
        for (target in listOf(" @players", "")) {
            BehaviorRig(mutableMapOf("species/horse.yml" to species("leap$target"))).use { rig ->
                assertTrue(!rig.load().failed)
                val body = rig.spawn("horse")
                rig.behaviors.raise(body, BehaviorEvent("petted"))
                rig.run()
                assertEquals(target.isEmpty(), rig.effects.done.any { it.startsWith("push ") })
            }
        }
    }

    @Test
    fun `every mechanic has a contract`() {
        assertEquals(CONTRACTS.keys, CORE_MECHANICS.map { it.id }.toSet())
    }

    @Test
    fun `every mechanic loads with its targeter and does its work`() {
        CONTRACTS.forEach { (id, contract) ->
            BehaviorRig(mutableMapOf("species/horse.yml" to species(contract.line))).use { rig ->
                val report = rig.load()
                assertEquals(emptyList<Any>(), report.diagnostics, id)
                rig.world.loadChunk(-1, 0)
                val body = rig.spawn("horse")
                rig.spawn("horse", x = 6.0)
                rig.mock.addPlayer().teleport(body.location.add(3.0, 0.0, 0.0))
                rig.run()
                rig.effects.done.clear()
                rig.models.journal.clear()

                rig.behaviors.raise(body, BehaviorEvent("petted"))
                rig.run(10)
                rig.effects.tickGoals()

                val seen = rig.effects.done + rig.models.journal
                if (contract.done == null) {
                    assertEquals(emptyList<String>(), seen, id)
                } else {
                    assertTrue(contract.done in seen, "$id: $seen ${rig.logs}")
                }
            }
        }
    }

    @Test
    fun `every mechanic reports a mistake in its arguments`() {
        CONTRACTS.forEach { (id, contract) ->
            BehaviorRig(mutableMapOf("species/horse.yml" to species(contract.broken))).use { rig ->
                val report = rig.load()
                assertTrue(report.diagnostics.isNotEmpty(), id)
            }
        }
    }

    @Test
    fun `a mechanic that cannot work warns once and does nothing`() {
        val line = listOf("particles{p=nothing}", "tint{color=red, bone=body}", "goal{name=dance}", "trust{add=1}")
        val actions = line.joinToString { "\"$it\"" }
        val species = species("sound{s=a}").replace("\"sound{s=a}\"", actions)
        val rig = BehaviorRig(mutableMapOf("species/horse.yml" to species)).also { this.rig = it }
        rig.load()
        val body = rig.spawn("horse")
        rig.run()

        repeat(2) {
            rig.behaviors.raise(body, BehaviorEvent("petted"))
            rig.run(6)
        }

        assertEquals(
            listOf("particles", "colour", "goal dance", "trust"),
            rig.logs.filter { "MAnimals" in it && "do nothing yet" !in it }.map { log ->
                listOf("particle", "colour", "goal dance", "trust").first { it in log }.let {
                    if (it == "particle") "particles" else it
                }
            },
        )
        assertTrue(rig.models.journal.none { it.startsWith("tint") })
    }

    @Test
    fun `a thrown rider is off the animal, with a chance that never comes it stays on`() {
        listOf("throw_rider{chance=100%}" to false, "throw_rider{chance=0%}" to true).forEach { (line, stays) ->
            BehaviorRig(mutableMapOf("species/horse.yml" to species(line))).use { rig ->
                rig.load()
                val body = rig.spawn("horse")
                val player = rig.mock.addPlayer()
                body.addPassenger(player)
                rig.run()
                assertTrue(body.passengers.isNotEmpty())

                rig.behaviors.raise(body, BehaviorEvent("petted"))
                rig.run(10)

                assertEquals(stays, body.passengers.isNotEmpty(), line)
            }
        }
    }
}
