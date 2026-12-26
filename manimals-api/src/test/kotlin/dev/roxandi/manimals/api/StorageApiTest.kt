package dev.roxandi.manimals.api

import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class StorageApiTest {
    @Test
    fun `a stored animal holds what it was given`() {
        val entry = StoredAnimal(UUID(1, 1), UUID(2, 2), NamespacedId.of("horse"), "Bella", byteArrayOf(7), 5)
        assertEquals(UUID(1, 1), entry.token)
        assertEquals(UUID(2, 2), entry.owner)
        assertEquals("Bella", entry.name)
        assertEquals(7, entry.data.single())
        assertEquals(5L, entry.tick)
        assertNull(entry.pending)
    }

    @Test
    fun `services have no storage by default`() {
        val services =
            object : MAnimals {
                override fun animals(): Animals = error("not used")

                override fun species(): Species = error("not used")

                override fun spawner(): Spawner = error("not used")

                override fun modules(): Modules = error("not used")

                override fun control(): AnimalControl = error("not used")

                override fun texts(): Texts = error("not used")

                override fun card(): CardSettings = error("not used")
            }
        assertNull(services.storage())
        assertNull(services.storedAnimals())
        assertNull(services.genetics())
        assertNull(services.reproduction())
        assertNull(services.taming())
        assertNull(services.pedigree())
        assertEquals(0L, services.gameTick())
    }
}

class PetApiTest {
    @Test
    fun `legacy providers can acknowledge admission without promising execution`() {
        val pet =
            object : Pet {
                override fun available(animal: Animal) = setOf("sit")

                override fun command(
                    animal: Animal,
                    player: UUID,
                    name: String,
                ) = name == "sit"
            }
        val animal = mockk<Animal>()
        val player = UUID(1, 2)
        assertEquals(setOf("sit"), pet.available(animal, player))
        val ticket = pet.submit(animal, player, "sit") as PetCommandResult.Accepted
        assertEquals(PetCommandExecution.UNTRACKED, ticket.execution)
        assertEquals(PetCommandResult.Rejected(PetCommandFailure.DENIED), pet.submit(animal, player, "stay"))
    }

    @Test
    fun `the commands are listed in order`() {
        assertEquals(listOf("follow", "stay", "sit", "home", "guard"), PetCommands.ALL)
        assertEquals("follow", PetCommands.FOLLOW)
        assertEquals("stay", PetCommands.STAY)
        assertEquals("sit", PetCommands.SIT)
        assertEquals("home", PetCommands.HOME)
        assertEquals("guard", PetCommands.GUARD)
    }
}

class CosmeticsApiTest {
    @Test
    fun `a cosmetic holds its renders and the reasons are named`() {
        val part = CosmeticRender.Part("saddle/leather")
        val items = mapOf("minecraft:saddle" to null)
        val cosmetic = Cosmetic("saddle", items, "saddle", mapOf("horse" to part), emptyMap(), false, null)
        assertEquals("saddle", cosmetic.slot)
        assertEquals(part, cosmetic.species["horse"])
        assertEquals(emptyList<String>(), cosmetic.hides)
        assertEquals(CosmeticRender.Composite(listOf(part)), CosmeticRender.Composite(listOf(part)))
        assertEquals("no_render", CosmeticReasons.NO_RENDER)
        assertEquals(
            listOf("not_a_cosmetic", "no_bone", "stage", "slot_full", "conflict", "too_many", "no_slot", "not_allowed"),
            listOf(
                CosmeticReasons.NOT_A_COSMETIC,
                CosmeticReasons.NO_BONE,
                CosmeticReasons.STAGE,
                CosmeticReasons.SLOT_FULL,
                CosmeticReasons.CONFLICT,
                CosmeticReasons.TOO_MANY,
                CosmeticReasons.NO_SLOT,
                CosmeticReasons.NOT_ALLOWED,
            ),
        )
    }

    @Test
    fun `services have no cosmetics, models or tracker by default`() {
        val services =
            object : MAnimals {
                override fun animals(): Animals = error("not used")

                override fun species(): Species = error("not used")

                override fun spawner(): Spawner = error("not used")

                override fun modules(): Modules = error("not used")

                override fun control(): AnimalControl = error("not used")

                override fun texts(): Texts = error("not used")

                override fun card(): CardSettings = error("not used")
            }
        assertNull(services.cosmetics())
        assertNull(services.models())
        assertNull(services.modelReadiness())
        assertNull(services.populations())
        assertNull(services.pet())
        assertEquals(emptyMap<String, Cosmetic>(), services.cosmeticCatalog())
    }
}

@Suppress("LongMethod", "MaxLineLength")
class ControlDefaultsTest {
    @Test
    fun `the control has no tracker or model by default and an attachment keeps its fit`() {
        val events = mutableListOf<Pair<String, Map<String, Any>>>()
        val control =
            object : AnimalControl {
                override fun needs(animal: Animal) = emptyMap<NamespacedId, Double>()

                override fun setNeeds(
                    animal: Animal,
                    values: Map<NamespacedId, Double>,
                ) = Unit

                override fun weight(animal: Animal) = 1.0

                override fun setWeight(
                    animal: Animal,
                    value: Double,
                ) = Unit

                override fun emit(
                    animal: Animal,
                    event: String,
                    args: Map<String, Any>,
                ) {
                    events += event to args
                }

                override fun damage(
                    animal: Animal,
                    amount: Double,
                    cause: String,
                ) = Unit
            }
        val animal =
            object : Animal {
                override val id = UUID(1, 1)
                override val species = NamespacedId.of("horse")
            }
        control.save(animal)
        val animals =
            object : Animals {
                override fun get(entity: org.bukkit.entity.Entity): Animal? = null
            }
        assertNull(animals.loaded(animal.id))
        assertEquals(RetirementResult.UNAVAILABLE, animals.retire(animal.id).toCompletableFuture().join())
        assertEquals(
            PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE),
            control.enqueuePetCommandFrom(animal, "sit", UUID(1, 2)) { true },
        )
        control.equipment(animal, emptyList())
        control.ridingPose(animal, null, 0.0, 0.0)
        assertNull(control.tracker(animal))
        assertNull(control.modelOf(animal))
        assertNull(control.body(animal))
        assertNull(control.stationAt(mockk()))
        assertEquals(false, control.inState(animal, "a"))
        assertEquals(false, control.handlesPetCommand(animal, "sit"))
        assertEquals(
            PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE),
            control.enqueuePetCommand(animal, "sit") { error("an unsupported command cannot be dispatched") },
        )
        control.emit(animal, "owner_join")
        assertEquals(listOf("owner_join" to emptyMap<String, Any>()), events)
        assertEquals(false, control.setSkin(animal, "x"))
        assertEquals(1.0, control.health(animal))
        assertEquals(CALM, control.mood(animal))
        assertEquals("", control.farm(animal))
        control.produce(animal, mockk(), emptyMap())
        assertEquals(emptyMap<String, Double>(), animal.geneNumbers)
        assertEquals(
            listOf(null, emptyMap<String, Double>(), 1.0, emptySet<String>(), null, null, 0L),
            listOf(
                animal.breed,
                animal.personality,
                animal.weight,
                animal.traits,
                animal.skin,
                animal.stage,
                animal.livedTicks,
            ),
        )
        assertEquals(emptyMap<NamespacedId, Double>(), animal.needs)
        assertEquals(emptyMap<String, Gene>(), animal.genes)
        val module =
            object : AnimalModule {
                override val id = NamespacedId.of("x")
            }
        val snapshot =
            object : ContentSnapshot {
                override val revision = 1L
            }
        module.onEnable(snapshot)
        module.onReload(snapshot)
        module.onDisable()
        module.onMaterialize(animal)
        module.onCheckpoint(animal)
        module.onDematerialize(animal)
        module.onRetire(animal)
        module.onForget(animal)
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        module.onLoad(mockk())
        assertEquals(false, module.onInteract(animal, mockk(), mockk()))
        assertEquals(emptySet<NamespacedId>(), module.requires + module.replaces)
        val core =
            object : MAnimals {
                override fun animals() = error("none")

                override fun species() = error("none")

                override fun spawner() = error("none")

                override fun modules() = error("none")

                override fun control() = control

                override fun texts() = error("none")

                override fun card() = CardSettings()
            }
        assertEquals(0L, core.gameTick())
        assertEquals(
            listOf(null, null, null, null, null, null, null, null, null, null, null),
            listOf(
                core.genetics(),
                core.reproduction(),
                core.ownership(),
                core.ownerIndex(),
                core.skins(),
                core.cosmetics(),
                core.models(),
                core.pet(),
                core.storage(),
                core.storedAnimals(),
                core.taming(),
            ),
        )
        assertNull(core.pedigree())
        assertEquals(emptyMap<String, Cosmetic>(), core.cosmeticCatalog())
        assertNull(core.riding())
        val input = RideInput(1.0, -1.0, jump = true, sprint = true)
        assertEquals(input, input.copy())
        assertEquals(input.hashCode(), input.copy().hashCode())
        assertEquals(listOf(1.0, -1.0, true, true), listOf(input.forward, input.strafe, input.jump, input.sprint))
        assertEquals(RideInput(), RideInput.NONE)
        assertEquals(true, input.toString().contains("forward"))
        val spec = RidingSpec(setOf("saddle"), minTrust = 60.0)
        assertEquals(spec, spec.copy())
        assertEquals(spec.hashCode(), spec.copy().hashCode())
        assertEquals(true, spec.toString().contains("saddle"))
        assertEquals(setOf("saddle"), spec.requires)
        assertEquals(RidingSpec.DEFAULT_GAITS, spec.gaits)
        assertEquals(60.0, spec.minTrust)
        assertEquals(emptyMap<String, String>(), spec.input + spec.controllers)
        val player = mockk<org.bukkit.entity.Player>()
        val mount = AnimalMountEvent(animal, player)
        mount.isCancelled = true
        assertEquals(true, mount.isCancelled)
        assertEquals(AnimalMountEvent.getHandlerList(), mount.handlers)
        assertEquals(AnimalDismountEvent.getHandlerList(), AnimalDismountEvent(animal, player).handlers)
        val steered = AnimalInputEvent(animal, player, input)
        assertEquals(input, steered.input)
        assertEquals(AnimalInputEvent.getHandlerList(), steered.handlers)
        assertEquals(RideReasons.FULL, "full")
        val state = RideState(0.2, 90.0)
        assertEquals(state, state.copy())
        assertEquals(state.hashCode(), state.copy().hashCode())
        assertEquals(true, state.toString().contains("yaw"))
        assertEquals(RideState(), RideState(0.0, 0.0))
        val context = RideContext(0.3, RidingSpec.DEFAULT_GAITS, "trot", false, 0.1, 0.2, 5.0)
        assertEquals(FlightSpec(), context.flight)
        assertEquals(spec.flight, context.flight.copy())
        assertEquals(220, context.flight.maxHeight)
        assertEquals(0.1, context.flight.staminaDrain)
        assertEquals(true, context.flight.glide && context.flight.dive)
        assertEquals(false, context.grounded || context.landing)
        assertEquals(0.0, context.pitch)
        assertEquals(Double.MAX_VALUE, context.clearance)
        assertEquals(null, state.vertical)
        val cell = Cell(1, 2, 3)
        assertEquals(listOf(1, 2, 3), listOf(cell.x, cell.y, cell.z))
        assertEquals(cell, cell.copy())
        assertEquals(cell.hashCode(), cell.copy().hashCode())
        assertEquals("Cell(x=1, y=2, z=3)", cell.toString())
        assertEquals(context, context.copy(load = 0.0))
        assertEquals(context.hashCode(), context.copy().hashCode())
        assertEquals(true, context.toString().contains("gait"))
        assertEquals(listOf(0.0, 1.0, null), listOf(context.load, context.draft, context.aim))
        assertEquals(listOf(0.3, 0.1, 0.2, 5.0), listOf(context.top, context.accel, context.brake, context.turnRate))
        val resolve = ControllerResolveEvent(animal, player, "ground")
        resolve.controller = "own"
        assertEquals(listOf("ground", "own"), listOf(resolve.situation, resolve.controller))
        assertEquals(ControllerResolveEvent.getHandlerList(), resolve.handlers)
        val still = MovementController { s, _, _ -> s }
        assertEquals(state, still.step(state, input, context))
        val skin = CompiledSkin("a", rarity = 0.5, gene = "g=cc")
        assertEquals(skin, skin.copy())
        assertEquals(skin.hashCode(), skin.copy().hashCode())
        assertEquals(true, skin.toString().contains("rarity"))
        assertEquals(
            listOf("a", null, emptyMap<String, StageAppearance>(), emptyMap<String, CosmeticRender?>(), 0.5, "g=cc"),
            listOf(skin.id, skin.name, skin.stages, skin.cosmetics, skin.rarity, skin.gene),
        )
        val attach = CosmeticRender.Attach("cosmetics/bow", "cos#head")
        assertEquals(attach, attach.copy())
        assertEquals(attach.hashCode(), attach.copy().hashCode())
        assertEquals(false, attach.sizeFromBone)
        assertEquals("cos#head", attach.bone)
        assertEquals("cosmetics/bow", attach.model)
        assertEquals(1.0, attach.fit.scale)
        assertEquals(true, attach.toString().contains("bow"))
    }
}
