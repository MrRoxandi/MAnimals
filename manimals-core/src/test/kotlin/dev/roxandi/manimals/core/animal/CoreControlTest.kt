package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalCommandAccepted
import dev.roxandi.manimals.api.AnimalCommandCompleted
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.PetCommandFailure
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.core.behavior.BehaviorRig
import dev.roxandi.manimals.core.behavior.Context
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import java.util.UUID

private const val SPECIES =
    """
    body: { type: HORSE, movement: ground }
    needs:
      hunger: { decay: 4/h }
    behavior:
      regions:
        activity:
          initial: idle
          states:
            idle: { after: 1h -> idle }
    """

private const val STAY =
    SPECIES + """
      triggers:
        - on: command{name=stay}
          do: [ "sound{s=quiet}" ]
    """

private const val PET = "capabilities: {behavior: true, taming: true, ownership: true, pet: true}"

private class CheckpointObserver(
    private val checkpoint: (Animal) -> Unit,
) : AnimalModule,
    OwnershipLifecycle {
    override val id = NamespacedId.of("checkpoint")
    val ownership = mutableListOf<String>()

    override fun onCheckpoint(animal: Animal) = checkpoint(animal)

    override fun bound(animal: Animal) {
        ownership += "bound:${animal.profile.id}"
    }

    override fun detached(
        animal: UUID,
        status: OwnerStatus,
    ) {
        ownership += status.name
    }
}

class QueuedOrderTest {
    @Test
    fun `a revoked decision stays out of saves and cannot leak its actions or consume another signal`() {
        val custom =
            SPECIES.replace(
                "idle: { after: 1h -> idle }",
                """idle:
              transitions:
                - on: command{name=sit} -> resting
            resting:
              on_enter:
                - "sound{s=sat}"
                - { mechanic: sound, s: later, delay: 2t }
      triggers:
        - on: signal{name=other}
          do: [ "sound{s=other}" ]""",
            )
        BehaviorRig(mutableMapOf("species/horse.yml" to custom)).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = rig.control()
            var authorized = true
            val ticket =
                control.enqueuePetCommand(animal, "sit") {
                    assertTrue(rig.threads.context != Context.ASYNC)
                    authorized
                } as PetCommandResult.Accepted
            control.emit(animal, "signal", mapOf("name" to "other"))
            rig.threads.beforeCompletion = {
                if (authorized) {
                    assertEquals("activity/idle", rig.state(body))
                    assertEquals(PetCommandExecution.PENDING, ticket.execution)
                    authorized = false
                }
            }
            rig.run(20)
            assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
            assertEquals("activity/idle", rig.state(body))
            assertEquals(
                listOf("other"),
                rig.effects.done
                    .filter { it.startsWith("sound ") }
                    .map { it.split(" ")[1] },
            )
            assertTrue(control.enqueuePetCommand(animal, "sit") { true } is PetCommandResult.Accepted)
            rig.run(20)
            assertEquals("activity/resting", rig.state(body))
            assertTrue(rig.effects.done.any { it.startsWith("sound later ") })
        }
    }
}

class CoreControlTest {
    @Test
    fun `detaching for a quiet profile cannot strand a command from a stale completion listener`() {
        val files =
            mutableMapOf(
                "species/horse.yml" to STAY,
                "profiles/quiet.yml" to "capabilities: {}",
                "profiles/pet.yml" to PET,
            )
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = rig.control()
            val first = control.enqueuePetCommand(animal, "stay") { true } as PetCommandResult.Accepted
            val completed = mutableListOf<AnimalCommandCompleted>()
            val changes = mutableListOf<String>()
            var nested: Boolean? = null
            var submitted: PetCommandResult? = null
            rig.mock.pluginManager.registerEvents(
                object : Listener {
                    @EventHandler
                    fun completed(e: AnimalCommandCompleted) {
                        completed += e
                        if (e.commandId != first.commandId) return
                        val current = checkNotNull(rig.binder.loaded(animal.id))
                        nested = rig.binder.policies.change(current, "pet")
                        val latest = checkNotNull(rig.binder.loaded(animal.id))
                        submitted = control.enqueuePetCommand(latest, "stay") { true }
                    }

                    @EventHandler
                    fun changed(e: AnimalProfileChanged) {
                        changes += e.current.id
                    }
                },
                MockBukkit.createMockPlugin(),
            )
            assertTrue(rig.binder.policies.change(animal, "quiet"))
            rig.run(20)
            assertEquals(listOf(first.commandId), completed.map { it.commandId })
            assertEquals(PetCommandExecution.FAILED_STALE, completed.single().execution)
            assertEquals(PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE), submitted)
            assertEquals(false, nested)
            assertEquals(listOf("quiet"), changes)
            assertNull(rig.behaviors.brain(body))
            val quiet = checkNotNull(rig.binder.loaded(animal.id))
            assertEquals("quiet", quiet.profile.id)
            assertTrue(rig.binder.policies.change(quiet, "pet"))
            assertEquals(listOf("quiet", "pet"), changes)
        }
    }

    @Test
    fun `neither checkpoint of a profile change can start a nested change`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES, "profiles/quiet.yml" to "capabilities: {}")
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val attempts = mutableListOf<Pair<String, Boolean>>()
            rig.modules +=
                object : AnimalModule {
                    override val id = NamespacedId.of("checkpoint")

                    override fun onCheckpoint(animal: Animal) {
                        val target = if (animal.profile.id == "legacy") "quiet" else "legacy"
                        attempts += animal.profile.id to rig.binder.policies.change(animal, target)
                    }
                }
            assertTrue(rig.binder.policies.change(animal, "quiet"))
            assertEquals(listOf("legacy" to false, "quiet" to false), attempts)
            assertEquals("quiet", checkNotNull(rig.binder.loaded(animal.id)).profile.id)
            assertNull(rig.behaviors.brain(body))
        }
    }

    @Test
    fun `a checkpoint reload that replaces the target policy leaves the current profile intact`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES, "profiles/pet.yml" to PET)
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val original = checkNotNull(rig.behaviors.brain(body))
            rig.modules +=
                object : AnimalModule {
                    override val id = NamespacedId.of("reload")

                    override fun onCheckpoint(animal: Animal) {
                        check(!rig.reload(mapOf("profiles/pet.yml" to "capabilities: {}")).failed)
                    }
                }
            assertFalse(rig.binder.policies.change(animal, "pet"))
            assertEquals("legacy", checkNotNull(rig.binder.loaded(animal.id)).profile.id)
            assertTrue(original === rig.behaviors.brain(body))
        }
    }

    @Test
    fun `a reload during the second checkpoint reports the saved profile and its current policy once`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES, "profiles/pet.yml" to PET)
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val changes = rig.profileChanges()
            val checkpoints = mutableListOf<String>()
            val observer =
                CheckpointObserver {
                    checkpoints += it.profile.id
                    if (checkpoints.size == 2) {
                        check(!rig.reload(mapOf("profiles/pet.yml" to "capabilities: {}")).failed)
                    }
                }
            rig.modules += observer
            val changed = rig.binder.policies.change(animal, "pet")
            val saved = checkNotNull(IndividualCodec().read(body.persistentDataContainer))
            val current = checkNotNull(rig.binder.loaded(animal.id))
            assertEquals(listOf("legacy", "pet"), checkpoints)
            assertEquals("pet", saved.profile.id)
            assertEquals("pet", current.profile.id)
            assertFalse(current.profile.allows("behavior"))
            assertNull(rig.behaviors.brain(body))
            assertTrue(changed)
            val event = changes.single()
            assertEquals(animal.id, event.id)
            assertEquals(animal.profile, event.previous)
            assertEquals(current.profile, event.current)
            assertEquals(listOf("bound:pet"), observer.ownership)
        }
    }

    @Test
    fun `unloading during the destination checkpoint preserves the commit without rebinding ownership`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES, "profiles/pet.yml" to PET)
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val changes = rig.profileChanges()
            val observer = CheckpointObserver { if (it.profile.id == "pet") rig.binder.release(body) }
            rig.modules += observer
            val changed = rig.binder.policies.change(animal, "pet")
            assertNull(rig.binder.loaded(animal.id))
            assertNull(rig.behaviors.brain(body))
            assertEquals(listOf("UNLOADED"), observer.ownership)
            val saved = checkNotNull(IndividualCodec().read(body.persistentDataContainer))
            assertEquals("pet", saved.profile.id)
            assertTrue(changed)
            assertEquals("pet", changes.single().current.id)
        }
    }

    @Test
    fun `unloading during destination visibility cannot attach a brain to the released body`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES, "profiles/pet.yml" to PET)
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val changes = rig.profileChanges()
            val policies = rig.binder.policies
            val restriction =
                policies.restrict { _, action, _ ->
                    if (action == ProfileAction.VISIBILITY) rig.binder.release(body)
                    true
                }
            restriction.use {
                val changed = policies.change(animal, "pet")
                assertNull(rig.binder.loaded(animal.id))
                assertNull(rig.behaviors.brain(body))
                assertTrue(changed)
                assertEquals("pet", changes.single().current.id)
            }
        }
    }

    private fun BehaviorRig.profileChanges(): List<AnimalProfileChanged> {
        val changes = mutableListOf<AnimalProfileChanged>()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun changed(event: AnimalProfileChanged) {
                    changes += event
                }
            },
            MockBukkit.createMockPlugin(),
        )
        return changes
    }

    @Test
    fun `unloading during the initial checkpoint aborts the profile change and attachment`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES, "profiles/pet.yml" to PET)
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val changes = rig.profileChanges()
            rig.modules +=
                object : AnimalModule {
                    override val id = NamespacedId.of("unload")

                    override fun onCheckpoint(animal: Animal) {
                        rig.binder.release(body)
                    }
                }
            assertFalse(rig.binder.policies.change(animal, "pet"))
            assertTrue(changes.isEmpty())
            assertNull(rig.binder.loaded(animal.id))
            assertNull(rig.behaviors.brain(body))
        }
    }

    @Test
    fun `a reload inside detach keeps its replacement brain and aborts the interrupted change`() {
        replacementCommand(reloadDuringDetach = true)
    }

    @Test
    fun `a replacement brain keeps the command submitted by a reload completion listener`() {
        replacementCommand(reloadDuringDetach = false)
    }

    private fun replacementCommand(reloadDuringDetach: Boolean) {
        val files = mutableMapOf("species/horse.yml" to STAY, "profiles/pet.yml" to PET)
        if (reloadDuringDetach) files["profiles/quiet.yml"] = "capabilities: {}"
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = rig.control()
            val first = control.enqueuePetCommand(animal, "stay") { true } as PetCommandResult.Accepted
            val completions = mutableListOf<AnimalCommandCompleted>()
            lateinit var replacement: PetCommandResult.Accepted
            rig.mock.pluginManager.registerEvents(
                object : Listener {
                    @EventHandler
                    fun completed(e: AnimalCommandCompleted) {
                        completions += e
                        if (e.commandId != first.commandId) return
                        if (reloadDuringDetach) {
                            check(!rig.reload(emptyMap()).failed)
                        } else {
                            val current = checkNotNull(rig.binder.loaded(animal.id))
                            check(rig.binder.policies.change(current, "pet"))
                        }
                        val pet = checkNotNull(rig.binder.loaded(animal.id))
                        replacement = control.enqueuePetCommand(pet, "stay") { true } as PetCommandResult.Accepted
                    }
                },
                MockBukkit.createMockPlugin(),
            )
            if (reloadDuringDetach) {
                assertFalse(rig.binder.policies.change(animal, "quiet"))
            } else {
                assertFalse(rig.reload(emptyMap()).failed)
            }
            rig.run(20)
            assertEquals(PetCommandExecution.EXECUTED, replacement.execution)
            val current = checkNotNull(rig.binder.loaded(animal.id))
            assertEquals(if (reloadDuringDetach) "legacy" else "pet", current.profile.id)
            rig.binder.release(body)
            assertEquals(listOf(first.commandId, replacement.commandId), completions.map { it.commandId })
            assertEquals(
                listOf(PetCommandExecution.FAILED_STALE, PetCommandExecution.EXECUTED),
                completions.map { it.execution },
            )
            assertNull(rig.behaviors.brain(body))
        }
    }

    @Test
    fun `a command submitted by a stale completion listener still requires validation`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to STAY)).use { rig ->
            assertFalse(rig.load().failed)
            val animal = checkNotNull(rig.binder.get(rig.spawn("horse")))
            val completions = mutableListOf<PetCommandExecution>()

            fun submit() = rig.control().enqueuePetCommand(animal, "stay") { false }

            rig.mock.pluginManager.registerEvents(
                object : Listener {
                    @EventHandler
                    fun completed(e: AnimalCommandCompleted) {
                        completions += e.execution
                        if (completions.size == 1) submit()
                    }
                },
                MockBukkit.createMockPlugin(),
            )
            submit()
            rig.run(20)
            assertEquals(List(2) { PetCommandExecution.FAILED_STALE }, completions)
        }
    }

    @Test
    fun `accepted and terminal events pair once through rejection invalidation failure and reload`() {
        val custom =
            SPECIES + """
      triggers:
        - on: command{name=sit}
          if: "false"
          do: [ "sound{s=quiet}" ]
        - on: command{name=stay}
          do: [ "sound{s=quiet}" ]
        """
        BehaviorRig(mutableMapOf("species/horse.yml" to custom)).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = rig.control()
            val events = mutableListOf<String>()
            val listener =
                object : Listener {
                    @EventHandler
                    fun accepted(e: AnimalCommandAccepted) {
                        events += "${e.id}:${e.commandId}:${e.name}"
                    }

                    @EventHandler
                    fun completed(e: AnimalCommandCompleted) {
                        assertFalse(rig.threads.context == Context.ASYNC)
                        events += "${e.id}:${e.commandId}:${e.execution}"
                    }
                }
            rig.mock.pluginManager.registerEvents(listener, MockBukkit.createMockPlugin())

            fun submit(
                name: String,
                valid: () -> Boolean = { true },
            ) = control.enqueuePetCommand(animal, name, valid) as PetCommandResult.Accepted

            assertTrue(control.enqueuePetCommand(animal, "missing") { true } is PetCommandResult.Rejected)
            val reload = submit("sit")
            assertTrue(control.enqueuePetCommand(animal, "sit") { true } is PetCommandResult.Rejected)
            repeat(2) { assertFalse(rig.reload(emptyMap()).failed) }
            val invalid = submit("sit") { false }
            rig.run()
            val error = submit("sit") { error("validation failed") }
            rig.run()
            val ignored = submit("sit")
            rig.run()
            val ran = submit("stay")
            rig.run()
            rig.binder.release(body)
            val expected =
                listOf(reload, invalid, error, ignored, ran)
                    .zip(
                        listOf("FAILED_STALE", "FAILED_STALE", "FAILED_ERROR", "FAILED_IGNORED", "EXECUTED"),
                    ).flatMap { (ticket, result) ->
                        val prefix = "${animal.id}:${ticket.commandId}:"
                        listOf(prefix + if (ticket === ran) "stay" else "sit", prefix + result)
                    }
            assertEquals(expected, events)
        }
    }

    @Test
    fun `a freeze during a refused delivery preserves the record through unload`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES)
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = rig.control()
            val codec = CounterCodec(1, NamespacedId.of("reproduction"))
            assertTrue(control.writeData(animal, codec, 1))
            assertFalse(
                control.reserveData(animal, codec, 0) {
                    files.clear()
                    assertFalse(rig.reload(emptyMap()).failed)
                    assertNull(control.profile(animal))
                    false
                },
            )
            rig.binder.release(body)
            assertFalse(rig.reload(mapOf("species/horse.yml" to SPECIES)).failed)
            rig.binder.bind(body)
            assertEquals(1, control.readData(animal, codec))
        }
    }

    @Test
    fun `a refused delivery restores only its own reservation even after revocation`() {
        val files = mutableMapOf("species/horse.yml" to SPECIES, "profiles/quiet.yml" to "capabilities: {}")
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = rig.control()
            val codec = CounterCodec(1, NamespacedId.of("reproduction"))
            assertFalse(control.reserveData(animal, codec, 0) { error("missing record") })
            assertTrue(control.writeData(animal, codec, 1))
            assertTrue(control.reserveData(animal, codec, 2) { true })
            assertEquals(2, control.readData(animal, codec))
            assertFalse(
                control.reserveData(animal, codec, 0) {
                    assertTrue(control.writeData(animal, codec, 3))
                    false
                },
            )
            assertFalse(
                control.reserveData(animal, codec, 0) {
                    assertEquals(0, control.readData(animal, codec))
                    assertTrue(rig.binder.policies.change(animal, "quiet"))
                    false
                },
            )
            assertFalse(control.reserveData(animal, codec, 4) { error("inactive capability") })
            assertFalse(control.writeData(animal, codec, 5))
            assertEquals(3, control.readData(animal, codec))
            rig.binder.release(body)
            rig.binder.bind(body)
            assertEquals(3, control.readData(animal, codec))
        }
    }

    @Test
    @Tag("MA-S02")
    fun `revocation hides needs and denies stale writes but preserves raw records`() {
        val quiet = "capabilities: {}\npolicies: {damage: safe}"
        val owned = "capabilities: {taming: true, ownership: true}"
        val files =
            mutableMapOf(
                "species/horse.yml" to SPECIES,
                "profiles/quiet.yml" to quiet,
                "profiles/owned.yml" to owned,
            )
        BehaviorRig(files).use { rig ->
            assertFalse(rig.load().failed)
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = rig.control()
            val hunger = NamespacedId.of("hunger")
            val bond = CounterCodec(1, NamespacedId.of("taming"))
            val seal = CounterCodec(1, NamespacedId.of("rp-documents"))
            val addon = CounterCodec(1)
            val policies = rig.binder.policies
            control.setNeeds(animal, mapOf(hunger to 37.0))
            control.setWeight(animal, 0.6)
            assertTrue(control.writeData(animal, addon, 4))
            assertTrue(control.writeData(animal, bond, 7))
            assertTrue(policies.change(animal, "quiet"))
            assertFalse(control.writeData(animal, addon, 5))
            assertFalse(control.writeData(animal, bond, 8))
            assertFalse(control.writeData(animal, seal, 1))
            assertEquals(4, control.readData(animal, addon))
            assertEquals(7, control.readData(animal, bond))
            control.setNeeds(animal, mapOf(hunger to 5.0))
            control.setWeight(animal, 0.1)
            assertTrue(control.needs(animal).isEmpty())
            assertEquals(1.0, control.weight(animal))
            assertFalse(control.setSkin(animal, "chestnut"))
            assertFalse(control.handlesPetCommand(animal, "sit"))
            assertNull(rig.behaviors.brain(body))
            val health = body.health
            control.damage(animal, 1.0, "hunger")
            assertEquals(health, body.health)
            assertTrue(policies.change(checkNotNull(rig.binder.get(body)), "owned"))
            assertTrue(control.writeData(animal, seal, 0))
            assertTrue(policies.change(checkNotNull(rig.binder.get(body)), "legacy"))
            assertEquals(37.0, control.needs(animal)[hunger])
            assertEquals(0.6, control.weight(animal))
            policies.restrict { _, action, _ -> action != ProfileAction.HARM }.use {
                control.damage(animal, 1.0, "hunger")
                assertEquals(health, body.health)
            }
            control.damage(animal, 1.0, "hunger")
            assertEquals(health - 1.0, body.health)
            rig.binder.release(body)
            assertFalse(policies.change(animal, "quiet"))
            assertFalse(control.writeData(animal, addon, 6))
            assertTrue(control.needs(animal).isEmpty())
            assertEquals(1.0, control.weight(animal))
        }
    }

    @Test
    @Tag("R-TAME-06")
    fun `skipped action conditions and empty chance branches leave commands ignored`() {
        val custom =
            SPECIES + """
      triggers:
        - on: command{name=sit}
          do:
            - { mechanic: sound, s: quiet, if: "false" }
        - on: command{name=stay}
          do:
            - chance: 0
              do: ["sound{s=never}"]
        - on: command{name=guard}
          do:
            - if: "false"
              then: ["sound{s=never}"]
              else: ["sound{s=bark}"]
            - sound{s=after}
            """
        BehaviorRig(mutableMapOf("species/horse.yml" to custom)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = CoreControl(rig.binder, rig.behaviors)
            val results =
                listOf("sit", "stay", "guard").map { name ->
                    val ticket = control.enqueuePetCommand(animal, name) { true } as PetCommandResult.Accepted
                    rig.run()
                    ticket.execution
                }
            val ignored = PetCommandExecution.FAILED_IGNORED
            assertEquals(listOf(ignored, ignored, PetCommandExecution.EXECUTED), results)
            val sounds =
                rig.effects.done
                    .filter { it.startsWith("sound ") }
                    .map { it.split(' ')[1] }
            assertEquals(listOf("bark", "after"), sounds)
        }
    }

    @Test
    @Tag("R-TAME-06")
    fun `a command keeps its inbox position and a blocked reaction reports failure`() {
        val custom =
            SPECIES + """
      triggers:
        - on: command{name=sit}
          if: "false"
          do:
            - sound{s=quiet}
            """
        BehaviorRig(mutableMapOf("species/horse.yml" to custom)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = CoreControl(rig.binder, rig.behaviors)
            val brain = checkNotNull(rig.behaviors.brain(body))
            assertFalse(control.handlesPetCommand(animal.copy(stage = "old"), "sit"))
            val ticket = control.enqueuePetCommand(animal, "sit") { true } as PetCommandResult.Accepted
            control.emit(animal, "signal", mapOf("name" to "custom"))
            assertEquals(listOf("command", "signal"), brain.inbox.map { it.name }.takeLast(2))
            rig.run()
            assertEquals(PetCommandExecution.FAILED_IGNORED, ticket.execution)
        }
    }

    @Test
    @Tag("R-TAME-06")
    fun `only a current command handler receives one order and custom signals remain independent`() {
        val custom =
            SPECIES.replace(
                "idle: { after: 1h -> idle }",
                """idle:
              transitions:
                - on: command{name=sit} -> resting
            resting:
              transitions:
                - on: signal{name=stay} -> idle""",
            )
        BehaviorRig(mutableMapOf("species/horse.yml" to custom)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = CoreControl(rig.binder, rig.behaviors)

            fun submit(name: String) = control.enqueuePetCommand(animal, name) { true }

            assertFalse(control.handlesPetCommand(animal, "stay"))
            assertEquals(PetCommandResult.Rejected(PetCommandFailure.UNHANDLED), submit("stay"))
            val ticket = submit("sit") as PetCommandResult.Accepted
            assertEquals(PetCommandExecution.PENDING, ticket.execution)
            assertEquals("activity/idle", rig.state(body))
            assertEquals(PetCommandResult.Rejected(PetCommandFailure.BUSY), submit("sit"))
            rig.run()
            assertEquals(PetCommandExecution.EXECUTED, ticket.execution)
            assertEquals("activity/resting", rig.state(body))
            assertFalse(control.handlesPetCommand(animal, "sit"))
            control.emit(animal, "signal", mapOf("name" to "stay"))
            rig.run()
            assertEquals("activity/idle", rig.state(body))
            val revoked = control.enqueuePetCommand(animal, "sit") { false } as PetCommandResult.Accepted
            rig.run()
            assertEquals(PetCommandExecution.FAILED_STALE, revoked.execution)
            assertEquals("activity/idle", rig.state(body))
            val pending = submit("sit") as PetCommandResult.Accepted
            rig.reload(mapOf("species/horse.yml" to SPECIES))
            assertEquals(PetCommandExecution.FAILED_STALE, pending.execution)
            assertFalse(control.handlesPetCommand(animal, "sit"))
            rig.reload(mapOf("species/horse.yml" to custom))
            assertTrue(control.handlesPetCommand(animal, "sit"))
            val last = submit("sit") as PetCommandResult.Accepted
            rig.binder.release(body)
            assertEquals(PetCommandExecution.FAILED_STALE, last.execution)
            assertEquals(PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE), submit("sit"))
        }
    }

    @Test
    @Tag("R-NEED-02")
    fun `a module changes the needs and the weight of a loaded animal inside their bounds`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = CoreControl(rig.binder, rig.behaviors)

            control.setNeeds(animal, mapOf(NamespacedId.of("hunger") to 140.0))
            assertEquals(100.0, control.needs(animal).getValue(NamespacedId.of("hunger")))
            control.setNeeds(animal, mapOf(NamespacedId.of("hunger") to -5.0))
            assertEquals(0.0, control.needs(animal).getValue(NamespacedId.of("hunger")))

            control.setWeight(animal, 1.5)
            assertEquals(1.0, control.weight(animal))
            control.setWeight(animal, -1.0)
            assertEquals(0.0, control.weight(animal))
            assertEquals(0.0, rig.binder.get(body)?.weight)
        }
    }

    @Test
    @Tag("R-BHV-06")
    fun `a module sends an event to the behavior of the animal`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            CoreControl(rig.binder, rig.behaviors).emit(animal, "need_low", mapOf("need" to "hunger"))
            val brain = checkNotNull(rig.behaviors.brain(body))
            val events = generateSequence { brain.inbox.poll() }.toList()
            val event = events.last { it.name == "need_low" }
            assertEquals("need_low", event.name)
            assertEquals("hunger", event.args["need"])
        }
    }

    @Test
    @Tag("R-NEED-03")
    fun `damage goes to the body and it hurts`() {
        BehaviorRig(mutableMapOf("species/horse.yml" to SPECIES)).use { rig ->
            rig.load()
            val body = rig.spawn("horse")
            val animal = checkNotNull(rig.binder.get(body))
            val control = CoreControl(rig.binder, rig.behaviors)
            val before = body.health
            control.damage(animal, 1.0, "starvation")
            assertEquals(before - 1.0, body.health, 1e-9)
            // No damage to an animal that is not loaded any more and no damage of zero.
            val other = animal.copy(id = java.util.UUID.randomUUID())
            control.damage(other, 1.0, "starvation")
            control.damage(animal, 0.0, "starvation")
            control.damage(animal, -1.0, "starvation")
            assertEquals(before - 1.0, body.health, 1e-9)
            control.emit(other, "need_low", emptyMap())
        }
    }
}
