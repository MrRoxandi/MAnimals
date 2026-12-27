@file:Suppress("StringShouldBeRawString")

package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.BehaviorState
import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.testkit.Fixtures
import org.bukkit.Material
import org.bukkit.entity.Mob
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.weather.LightningStrikeEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.entity.LightningStrikeMock
import org.mockbukkit.mockbukkit.entity.LivingEntityMock
import java.util.UUID

private const val WOLF = "body: { type: HORSE, movement: ground }\ntags: ['#predator']"

/** Every event of the world answers with a sound of its own name. */
private fun listener(vararg events: String) =
    horse(
        "regions:\n  activity:\n    states:\n      idle: {}\ntriggers:\n" +
            events.joinToString("\n") { "  - { on: \"$it\", do: [ \"sound{s='$it'}\" ] }" },
    )

class BehaviorSensesTest {
    private var rig: BehaviorRig? = null

    private fun rig(
        vararg files: Pair<String, String>,
        config: String? = null,
        setUp: BehaviorRig.() -> Unit = {},
    ): BehaviorRig =
        BehaviorRig(mutableMapOf(*files), config).also {
            rig = it
            it.setUp()
            val report = it.load()
            assertTrue(!report.failed, report.diagnostics.toString())
        }

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun BehaviorRig.heard(): List<String> =
        effects.done
            .filter { it.startsWith("sound") }
            .map {
                it
                    .removePrefix("sound ")
                    .removeSuffix(" 1.0 1.0")
            }.also { effects.done.clear() }

    @Test
    fun `a second passerby triggers a group once and spectators do not count`() {
        val rig = rig("species/horse.yml" to listener("player_group{r=8}"))
        val body = rig.spawn("horse")
        val player = rig.mock.addPlayer()
        player.teleport(body.location.add(4.0, 0.0, 0.0))
        val other = rig.mock.addPlayer()
        other.gameMode = org.bukkit.GameMode.SPECTATOR
        other.teleport(body.location.add(5.0, 0.0, 0.0))
        rig.run(8)
        assertEquals(emptyList<String>(), rig.heard())
        other.gameMode = org.bukkit.GameMode.SURVIVAL
        rig.run(15)
        assertEquals(listOf("player_group{r=8}"), rig.heard())
    }

    @Test
    fun `players and predators that come near are noticed once`() {
        val rig =
            rig(
                "species/horse.yml" to listener("player_near{r=8}", "sense{tag=#predator, r=8}"),
                "species/wolf.yml" to WOLF,
            )
        val body = rig.spawn("horse")
        rig.run()
        assertEquals(emptyList<String>(), rig.heard())

        val player = rig.mock.addPlayer()
        player.teleport(body.location.add(4.0, 0.0, 0.0))
        rig.spawn("wolf", x = 5.0)
        rig.run(15)
        assertEquals(listOf("player_near{r=8}", "sense{tag=#predator, r=8}"), rig.heard().sorted())

        player.teleport(body.location.add(30.0, 0.0, 0.0))
        rig.run()
        player.teleport(body.location.add(4.0, 0.0, 0.0))
        rig.run()
        assertEquals(listOf("player_near{r=8}"), rig.heard())
    }

    @Test
    fun `the time and the weather of the world are events and values`() {
        val rig =
            rig(
                "species/horse.yml" to
                    listener("day", "night", "weather_change", "thunder") +
                    "\n    - { on: petted, if: \"night & weather = thunder\", do: [ \"sound{s=dark}\" ] }",
            )
        val body = rig.spawn("horse")
        rig.world.time = 1_000
        rig.run()

        rig.world.time = 14_000
        rig.world.setStorm(true)
        rig.world.isThundering = true
        rig.run()
        assertEquals(listOf("night", "thunder", "weather_change"), rig.heard().sorted())
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run()
        assertEquals(listOf("dark"), rig.heard())

        rig.world.time = 500
        rig.world.isThundering = false
        rig.run()
        assertEquals(listOf("day", "weather_change"), rig.heard().sorted())
    }

    @Test
    fun `thunder is heard only near the strike`() {
        val rig =
            rig(
                "species/horse.yml" to listener("sound{type=thunder}"),
                config = "behavior: { hearing_radius: 10 }",
            )
        rig.spawn("horse")
        rig.spawn("horse", x = 50.0)
        rig.run()
        val bolt = LightningStrikeMock(rig.mock, UUID.randomUUID())
        bolt.location = rig.world.getBlockAt(3, 5, 0).location

        rig.mock.pluginManager.callEvent(
            LightningStrikeEvent(rig.world, bolt, LightningStrikeEvent.Cause.WEATHER),
        )
        rig.run()

        assertEquals(listOf("sound{type=thunder}"), rig.heard())
    }

    @Test
    fun `damage, low health and a click reach the animal, a carrier too`() {
        val events =
            arrayOf("damaged{by=environment}", "damaged{by=horse}", "low_health", "interact{item=minecraft:carrot}")
        val rig =
            rig(
                "species/horse.yml" to listener(*events),
                "species/drake.yml" to
                    listener(*events).replace(
                        "body: { type: HORSE, movement: ground }",
                        "body: { type: carrier, hitbox: { width: 1, height: 1 }, movement: ground }",
                    ),
            )
        listOf("horse", "drake").forEach { species ->
            val body = rig.spawn(species)
            rig.run()
            body.health = body.health
            (body as LivingEntityMock).simulateDamage(1.0, null as org.bukkit.entity.Entity?)
            rig.run()
            assertEquals(listOf("damaged{by=environment}"), rig.heard(), species)

            body.health = 1.0
            rig.run()
            assertEquals(listOf("low_health"), rig.heard(), species)

            val player = rig.mock.addPlayer()
            player.inventory.setItemInMainHand(ItemStack(Material.CARROT))
            rig.mock.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND))
            rig.mock.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND))
            rig.run()
            assertEquals(listOf("interact{item=minecraft:carrot}"), rig.heard(), species)
            rig.binder.release(body)
            body.remove()
        }
    }

    @Test
    @Tag("R-EXP-03")
    fun `a search further than max_radius is cut to it`() {
        val rig =
            rig(
                "species/horse.yml" to
                    horse(
                        """
                        regions:
                          activity:
                            states:
                              idle: {}
                        triggers:
                          - { on: petted, if: "near(#predator, 500)", do: [ "sound{s=near}" ] }
                          - { on: petted, if: "owner_near(500)", do: [ "sound{s=owner}" ] }
                        """,
                    ),
                "species/wolf.yml" to WOLF,
                config = "behavior: { max_radius: 20 }",
            )
        val body = rig.spawn("horse")
        val wolf = rig.spawn("wolf", x = 40.0)

        fun ask(): List<String> {
            rig.behaviors.raise(body, BehaviorEvent("petted"))
            rig.run(10)
            return rig.heard()
        }
        ask()
        assertEquals(emptyList<String>(), ask())
        assertTrue(rig.logs.any { "max_radius (20.0)" in it }, rig.logs.toString())

        wolf.teleport(body.location.add(15.0, 0.0, 0.0))
        ask()
        assertEquals(listOf("near"), ask())
    }

    @Test
    fun `targeters find their places`() {
        val moves =
            listOf("block{type=stone, r=6}", "var{name=spot}", "var{name=far}", "nearest{species=wolf}", "threat")
        val rig =
            rig(
                "species/horse.yml" to
                    horse(
                        "vars:\n  spot: { type: location, initial: \"10,5,3\" }\n" +
                            "  far: { type: location, initial: \"nowhere,1,2,3\" }\n" +
                            "regions:\n  activity:\n    states:\n      idle: {}\ntriggers:\n" +
                            moves
                                .mapIndexed { index, target ->
                                    "  - { on: \"signal:m$index\", do: [ \"move_to @$target\" ] }"
                                }.joinToString("\n"),
                    ),
                "species/wolf.yml" to WOLF,
            )
        val body = rig.spawn("horse")
        // The search reads only loaded chunks; the stone is in the chunk west of the horse.
        rig.world.loadChunk(-1, 0)
        rig.world.getBlockAt(-3, 5, 2).type = Material.STONE
        rig.spawn("wolf", z = 7.0)
        rig.run()

        fun walk(index: Int): List<String> {
            rig.effects.done.clear()
            rig.behaviors.raise(body, BehaviorEvent("signal", mapOf("name" to "m$index")))
            rig.run(6)
            rig.effects.tickGoals()
            return rig.effects.done.filter { it.startsWith("walk") }
        }
        assertEquals(listOf("walk -3 2 1.0"), walk(0))
        assertEquals(listOf("walk 10 3 1.0"), walk(1))
        // An empty target skips the order, leaving the previous destination in place.
        assertEquals(listOf("walk 10 3 1.0"), walk(2))
        assertEquals(listOf("walk 0 7 1.0"), walk(3))
        // The nearest predator is the threat while nobody has hurt the animal.
        assertEquals(listOf("walk 0 7 1.0"), walk(4))

        val player = rig.mock.addPlayer()
        rig.world.loadChunk(0, -1)
        player.teleport(body.location.add(0.0, 0.0, -5.0))
        (body as LivingEntityMock).simulateDamage(1.0, player)
        assertEquals(listOf("walk 0 -5 1.0"), walk(4))

        // A block in a chunk that is not loaded is not looked at, so the search does not load the chunk.
        rig.world.unloadChunk(-1, 0)
        assertEquals(listOf("walk 0 -5 1.0"), walk(0))
        assertEquals(false, rig.world.isChunkLoaded(-1, 0))
    }

    @Test
    fun `flee without a threat fails once on timeout instead of reporting arrival`() {
        val behavior = horse("regions:\n  activity:\n    states:\n      escape:\n        goal: flee{r=6}")
        val rig = rig("species/horse.yml" to behavior)
        val body = rig.spawn("horse", 8.0, 8.0)
        rig.run()
        val brain = checkNotNull(rig.behaviors.brain(body))
        repeat(100) { rig.effects.tickGoals() }
        assertEquals(100, rig.effects.done.count { it.startsWith("walk") })
        repeat(3) { rig.effects.tickGoals() }
        assertEquals(listOf("no_path", "goal_failed"), brain.inbox.map { it.name })
        assertEquals("halt", rig.effects.done.last())
    }

    @Test
    @Suppress("LongMethod")
    fun `goals walk, finish and fail`() {
        val rig =
            rig(
                "species/horse.yml" to
                    horse(
                        """
                        regions:
                          activity:
                            initial: graze
                            states:
                              graze:
                                goal: graze{blocks=[stone]}
                                transitions:
                                  - on: goal_failed -> flee
                              flee:
                                goal: flee{r=4, target=players}
                                transitions:
                                  - on: goal_done -> follow
                              follow:
                                goal: follow{target=players, distance=2}
                                transitions:
                                  - on: petted -> look
                              look:
                                goal: look_at
                                transitions:
                                  - on: petted -> rest
                              rest:
                                goal: stop
                        """,
                    ),
            )
        rig.world.loadChunk(-1, 0)
        val body = rig.spawn("horse")
        val player = rig.mock.addPlayer()
        player.teleport(body.location.add(2.0, 0.0, 0.0))

        fun tick(): List<String> {
            rig.run(6)
            rig.effects.done.clear()
            rig.effects.tickGoals()
            return rig.effects.done.toList()
        }
        assertEquals(listOf("halt"), tick())
        assertEquals(listOf("walk -2 0 1.0"), tick().also { assertEquals("activity/flee", rig.state(body)) })
        player.teleport(body.location.add(9.0, 0.0, 0.0))
        tick()
        // Only owner follow has a limit on consecutive attempts without progress.
        repeat(110) { rig.effects.tickGoals() }
        assertEquals(listOf("walk 9 0 1.0"), tick())
        assertEquals("activity/follow", rig.state(body))
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        assertEquals(listOf("look 9 0"), tick())
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        assertEquals(listOf("halt"), tick())

        rig.world.getBlockAt(3, 4, 0).type = Material.STONE
        rig.binder.release(body)
        body.remove()
        val grazer = rig.spawn("horse")
        rig.run(1)
        rig.effects.done.clear()
        rig.effects.tickGoals()
        assertEquals(listOf("walk 3 0 1.0"), rig.effects.done)
        grazer.teleport(
            rig.world
                .getBlockAt(3, 5, 0)
                .location
                .add(0.5, 0.0, 0.5),
        )
        rig.effects.done.clear()
        rig.effects.tickGoals()
        assertEquals(listOf("halt", "look 3 0"), rig.effects.done)
    }

    @Test
    fun `a carrier is moved by the plugin itself`() {
        val rig =
            rig(
                "species/drake.yml" to
                    "body: { type: carrier, hitbox: { width: 1, height: 1 }, movement: ground }\n" +
                    "behavior:\n  regions:\n    activity:\n      states:\n        roam: { goal: wander }",
            )
        rig.spawn("drake")

        rig.run(4)

        assertTrue(rig.effects.driven.isEmpty())
        assertTrue(rig.effects.done.count { it.startsWith("walk") } >= 3, rig.effects.done.toString())
    }

    @Test
    @Tag("R-BHV-19")
    fun `a state in code is entered, ticked until it is done and left`() {
        val calls = mutableListOf<String>()
        val type =
            object : BehaviorStateType {
                override val id = NamespacedId.of("dragons", "breath")
                override val priority = 0

                override fun create(params: Map<String, String>) =
                    object : BehaviorState {
                        private var ticks = 0

                        override fun onEnter(
                            animal: Animal,
                            body: Mob,
                        ) {
                            calls += "enter ${params["range"]}"
                        }

                        override fun onTick(
                            animal: Animal,
                            body: Mob,
                        ): BehaviorStatus {
                            calls += "tick"
                            return if (++ticks < 2) BehaviorStatus.RUNNING else BehaviorStatus.DONE
                        }

                        override fun onExit(
                            animal: Animal,
                            body: Mob,
                        ) {
                            calls += "exit"
                        }
                    }
            }
        val rig =
            rig(
                "species/horse.yml" to
                    horse(
                        """
                        regions:
                          activity:
                            initial: breathe
                            states:
                              breathe:
                                class: "dragons:breath"
                                params: { range: 4 }
                                transitions:
                                  - on: goal_done -> idle
                              idle:
                                after: 1m -> breathe
                        """,
                    ),
            ) { registries.behaviorStates.register(type) }
        val body = rig.spawn("horse")

        rig.run(30)

        assertEquals(listOf("enter 4", "tick", "tick", "exit"), calls)
        assertEquals("activity/idle", rig.state(body))
    }

    @Test
    @Tag("R-BHV-21")
    fun `reload keeps a running state only while its class and parameters match`() {
        val calls = mutableListOf<String>()

        fun type(name: String) =
            object : BehaviorStateType {
                override val id = NamespacedId.of("dragons", name)

                override fun create(params: Map<String, String>) =
                    object : BehaviorState {
                        private val key = "$name ${params.getValue("range")}"

                        override fun onEnter(
                            animal: Animal,
                            body: Mob,
                        ) {
                            calls += "enter $key"
                        }

                        override fun onTick(
                            animal: Animal,
                            body: Mob,
                        ): BehaviorStatus {
                            if (calls.last() != "tick $key") calls += "tick $key"
                            return BehaviorStatus.RUNNING
                        }

                        override fun onExit(
                            animal: Animal,
                            body: Mob,
                        ) {
                            calls += "exit $key"
                        }
                    }
            }

        fun species(
            name: String,
            range: Int,
        ) = horse("regions: {activity: {states: {search: {class: 'dragons:$name', params: {range: $range}}}}}")

        val file = "species/horse.yml"
        val rig =
            rig(file to species("hunt", 4)) {
                registries.behaviorStates.register(type("hunt"))
                registries.behaviorStates.register(type("track"))
            }
        val body = rig.spawn("horse")
        rig.run(10)
        for (replacement in listOf(species("hunt", 4), species("hunt", 6), species("track", 6))) {
            val report = rig.reload(mapOf(file to replacement))
            assertTrue(!report.failed, report.diagnostics.toString())
            rig.run(10)
        }
        assertEquals("activity/search", rig.state(body))
        assertEquals(
            listOf(
                "enter hunt 4",
                "tick hunt 4",
                "exit hunt 4",
                "enter hunt 6",
                "tick hunt 6",
                "exit hunt 6",
                "enter track 6",
                "tick track 6",
            ),
            calls,
        )
    }

    @Test
    fun `broken settings keep their defaults and are errors`() {
        val config =
            "behavior: { period: 0, force_priority: high, max_radius: -1, threat_memory: soon, low_health: 2 }"
        val rig = BehaviorRig(mutableMapOf("species/wolf.yml" to WOLF), config).also { this.rig = it }

        val report = rig.load()

        assertTrue(report.failed)
        assertEquals(5, report.diagnostics.size, report.diagnostics.toString())
    }

    @Test
    fun `words without a module are named in one warning`() {
        val behavior =
            """
            regions:
              activity:
                states:
                  idle: {}
            triggers:
              - { on: petted, do: [ "need{type=hunger, add=1}", "sound{s=a} @rider" ] }
              - { on: owner_join, do: [ "sound{s=a}" ] }
              - { on: owner_leave, do: [ "sound{s=a}" ] }
              - { on: command, do: [ "sound{s=a}" ] }
              - { on: mount, do: [ "sound{s=a}" ] }
              - { on: dismount, do: [ "sound{s=a}" ] }
              - { on: danger, do: [ "sound{s=a}" ] }
              - { on: herd_leader_changed, do: [ "sound{s=a}" ] }
              - { on: stage_change, do: [ "sound{s=a}" ] }
            """
        val rig = BehaviorRig(mutableMapOf("species/horse.yml" to horse(behavior))).also { this.rig = it }

        rig.load()

        assertEquals(
            listOf("MAnimals: behaviors use words that do nothing yet: @rider"),
            rig.logs.filter { "do nothing yet" in it },
        )
    }

    @Test
    fun `the numbers of goals and mechanics are settings`() {
        val config =
            "behavior: { wander_radius: 1, flee_radius: 2, follow_distance: 4, jump_power: 5, " +
                "leap_power: 6, carrier_speed: 7 }"
        val rig = BehaviorRig(mutableMapOf("species/wolf.yml" to WOLF), config).also { this.rig = it }

        val settings = checkNotNull(rig.load().snapshot).behavior

        assertEquals(
            listOf(1.0, 2.0, 4.0, 5.0, 6.0, 7.0),
            with(settings) { listOf(wanderRadius, fleeRadius, followDistance, jumpPower, leapPower, carrierSpeed) },
        )
    }

    @Test
    fun `every example compiles with its behavior`() {
        val rig =
            BehaviorRig(
                Fixtures.all().filterKeys { it.endsWith(".yml") && '/' in it }.toMutableMap(),
                plugins = { it == "RoseLoot" },
            )
        this.rig = rig

        val report = rig.load()

        assertTrue(!report.failed, report.diagnostics.joinToString("\n"))
        val horse =
            report.snapshot
                ?.behaviors
                ?.get(NamespacedId.of("horse"))
        assertTrue(horse != null && horse.regions.isNotEmpty())
        assertNull(report.snapshot?.behaviors?.get(NamespacedId.of("nothing")))
    }
}
