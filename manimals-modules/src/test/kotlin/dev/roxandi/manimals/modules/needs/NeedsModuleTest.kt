package dev.roxandi.manimals.modules.needs

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.NeedSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.modules.shared.FakeRegistries
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

private class TestAnimal(
    override val species: NamespacedId,
    override val id: UUID = UUID.randomUUID(),
    override val needs: Map<NamespacedId, Double> = emptyMap(),
    override val weight: Double = 1.0,
) : Animal

private data class Sent(
    val event: String,
    val args: Map<String, Any>,
)

private class FakeControl : AnimalControl {
    var values: Map<NamespacedId, Double> = emptyMap()
    var weight: Double = 1.0
    val events = mutableListOf<Sent>()
    val hits = mutableListOf<Pair<Double, String>>()

    override fun needs(animal: Animal): Map<NamespacedId, Double> = values

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) {
        this.values = this.values + values
    }

    override fun weight(animal: Animal): Double = weight

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) {
        weight = value
    }

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) {
        events += Sent(event, args)
    }

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) {
        hits += amount to cause
    }
}

private class FakeServices(
    private val species: Map<NamespacedId, CompiledSpecies>,
    val control: FakeControl,
) : MAnimals {
    override fun animals(): Animals = error("not used")

    override fun species(): Species =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = species[id]

            override fun all(): Collection<CompiledSpecies> = species.values
        }

    override fun spawner(): Spawner = error("not used")

    override fun modules(): Modules = error("not used")

    override fun control(): AnimalControl = control

    override fun texts(): Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ): String = values.entries.fold(key) { text, (name, value) -> text.replace("{$name}", value) }
        }

    override fun card(): CardSettings = CardSettings()
}

private val SNAPSHOT =
    object : ContentSnapshot {
        override val revision: Long = 1
    }

private fun species(
    needs: Map<String, NeedSpec>,
    id: String = "cow",
): CompiledSpecies =
    CompiledSpecies(
        id = NamespacedId.of(id),
        name = null,
        body = BodySpec.Vanilla(EntityType.COW),
        movement = MovementClass.GROUND,
        stages = emptyList(),
        modules = emptyList(),
        animations = emptyMap(),
        animationFallback = emptyMap(),
        tags = emptySet(),
        genes = emptyMap(),
        personality = emptyMap(),
        needs = needs.entries.associate { (name, spec) -> needId(name) to spec },
        breeds = emptyMap(),
        cosmeticSlots = emptyMap(),
        maxAttached = null,
        removedGoals = emptySet(),
    )

private fun need(
    name: String,
    perHour: Double?,
    low: Double = 30.0,
    critical: Double = 10.0,
): Pair<String, NeedSpec> = name to NeedSpec(perHour?.div(72_000.0), low, critical)

private fun needId(name: String): NamespacedId = NamespacedId.parse(name) ?: NamespacedId.of(name)

class NeedsModuleTest {
    @Test
    fun `a hundred unbinds discard threshold and fractional damage caches`() {
        module.onEnable(SNAPSHOT)
        val hunger = needId("hunger")
        val thirst = needId("thirst")
        control.weight = 0.5
        repeat(100) {
            val cow = TestAnimal(NamespacedId.of("cow"))
            control.values = mapOf(hunger to 0.0, thirst to 0.0)
            module.onSimulate(SimulationTurn(cow, dev.roxandi.manimals.api.Lod.FULL, 10_000))
            module.onDematerialize(cow)
        }
        for (field in listOf("statuses", "pendingDamage")) {
            val cache = module.javaClass.getDeclaredField(field).apply { isAccessible = true }
            assertTrue((cache.get(module) as Map<*, *>).isEmpty())
        }
    }

    private val control = FakeControl()
    private val cow = species(mapOf(need("hunger", 4.0), need("thirst", 6.0)))
    private val services = FakeServices(mapOf(NamespacedId.of("cow") to cow), control)
    private val module = NeedsModule(services)
    private val animal = TestAnimal(NamespacedId.of("cow"))

    private fun turn(
        elapsed: Long = 1,
        speed: Double = 0.0,
        catchUp: Boolean = false,
    ) = SimulationTurn(animal, dev.roxandi.manimals.api.Lod.FULL, elapsed, catchUp, speed)

    @Test
    @Tag("R-NEED-01")
    fun `the module registers the five standard needs`() {
        val registries = FakeRegistries()
        module.onLoad(registries)
        assertEquals(
            listOf("hunger", "thirst", "energy", "social", "comfort"),
            registries.needs.all().map { it.id.path },
        )
    }

    @Test
    @Tag("R-NEED-01")
    fun `an hour takes four points of hunger and six of thirst`() {
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 100.0, NamespacedId.of("thirst") to 100.0)
        module.onSimulate(turn(elapsed = 72_000, catchUp = true))
        assertEquals(96.0, control.values.getValue(NamespacedId.of("hunger")), 1e-9)
        assertEquals(94.0, control.values.getValue(NamespacedId.of("thirst")), 1e-9)
    }

    @Test
    @Tag("R-NEED-01")
    fun `a need the species names without decay uses the default speed`() {
        val camel = species(mapOf("hunger" to NeedSpec()), id = "camel")
        val fake = FakeServices(mapOf(NamespacedId.of("camel") to camel), control)
        val module = NeedsModule(fake)
        module.onEnable(SNAPSHOT)
        module.onSimulate(
            SimulationTurn(TestAnimal(NamespacedId.of("camel")), dev.roxandi.manimals.api.Lod.FULL, 72_000),
        )
        assertEquals(96.0, control.values.getValue(NamespacedId.of("hunger")), 1e-9)
    }

    @Test
    @Tag("R-NEED-01")
    fun `a need of an addon without decay does not fall`() {
        val dragon = species(mapOf("hunger" to NeedSpec(), "dragons:magic" to NeedSpec()), id = "dragon")
        val fake = FakeServices(mapOf(NamespacedId.of("dragon") to dragon), control)
        NeedsModule(fake)
            .also { it.onEnable(SNAPSHOT) }
            .onSimulate(
                SimulationTurn(TestAnimal(NamespacedId.of("dragon")), dev.roxandi.manimals.api.Lod.FULL, 72_000),
            )
        assertEquals(100.0, control.values.getValue(NamespacedId.of("dragons", "magic")), 1e-9)
    }

    @Test
    @Tag("R-BRG-02")
    fun `the season of the world multiplies the decay of a need that names it`() {
        val wintered =
            species(
                mapOf(
                    "hunger" to
                        NeedSpec(
                            decay = 4.0 / 72_000.0,
                            seasons = mapOf("winter" to 1.5, "summer" to 0.5),
                        ),
                ),
            )
        val fake = FakeServices(mapOf(NamespacedId.of("cow") to wintered), control)
        val module = NeedsModule(fake)
        module.onEnable(SNAPSHOT)
        val hunger = NamespacedId.of("hunger")

        control.values = mapOf(hunger to 100.0)
        module.onSimulate(SimulationTurn(animal, dev.roxandi.manimals.api.Lod.FULL, 72_000, season = "winter"))
        assertEquals(94.0, control.values.getValue(hunger), 1e-9)

        control.values = mapOf(hunger to 100.0)
        module.onSimulate(SimulationTurn(animal, dev.roxandi.manimals.api.Lod.FULL, 72_000, season = "summer"))
        assertEquals(98.0, control.values.getValue(hunger), 1e-9)

        // A season the need does not name, or no season at all, is 1.
        control.values = mapOf(hunger to 100.0)
        module.onSimulate(SimulationTurn(animal, dev.roxandi.manimals.api.Lod.FULL, 72_000, season = "spring"))
        assertEquals(96.0, control.values.getValue(hunger), 1e-9)
    }

    @Test
    @Tag("R-NEED-08")
    fun `need_low and need_critical follow a downward crossing with hysteresis`() {
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 40.0, NamespacedId.of("thirst") to 100.0)
        // One hour: hunger 40 → 36, no crossing.
        module.onSimulate(turn(elapsed = 72_000))
        assertTrue(control.events.isEmpty())
        // Eleven hours more: hunger 36 → 0; both events.
        module.onSimulate(turn(elapsed = 11 * 72_000L))
        assertEquals(
            listOf("need_low" to "hunger", "need_critical" to "hunger"),
            control.events.filter { it.args["need"] == "hunger" }.map { it.event to it.args["need"] },
        )
        // The need rose above the threshold by the hysteresis again (a feeding mechanic would do it), so the
        // events repeat on the next fall.
        control.events.clear()
        control.values = control.values + (NamespacedId.of("hunger") to 36.0)
        module.onSimulate(turn())
        module.onSimulate(turn(elapsed = 10 * 72_000L))
        assertEquals(2, control.events.count { it.args["need"] == "hunger" })
    }

    @Test
    @Tag("R-NEED-08")
    fun `a need that hovers under the threshold is reported once`() {
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 100.0, NamespacedId.of("thirst") to 100.0)
        repeat(23) { module.onSimulate(turn(elapsed = 72_000)) }
        assertEquals(1, control.events.count { it.event == "need_low" && it.args["need"] == "hunger" })
        assertEquals(1, control.events.count { it.event == "need_critical" && it.args["need"] == "hunger" })
    }

    @Test
    @Tag("R-NEED-03")
    fun `hunger at zero loses weight and then health with the cause starvation`() {
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 0.0, NamespacedId.of("thirst") to 80.0)
        control.weight = 0.5
        module.onSimulate(turn(elapsed = 72_000, catchUp = true))
        assertEquals(0.5, control.weight)
        assertEquals(1.0 to "starvation", control.hits.single())
    }

    @Test
    @Tag("R-NEED-04")
    fun `thirst at zero hurts with the cause dehydration`() {
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 80.0, NamespacedId.of("thirst") to 0.0)
        module.onSimulate(turn(elapsed = 72_000, catchUp = true))
        assertEquals(2.0 to "dehydration", control.hits.single())
    }

    @Test
    @Tag("R-NEED-04")
    fun `a species with thirst alone takes dehydration damage`() {
        val thirsty = species(mapOf(need("thirst", 6.0)))
        val onlyWater = NeedsModule(FakeServices(mapOf(thirsty.id to thirsty), control))
        control.values = mapOf(needId("thirst") to 0.0)
        onlyWater.onSimulate(turn(elapsed = 72_000, catchUp = true))
        assertEquals(2.0 to "dehydration", control.hits.singleOrNull())
        assertEquals(1.0, control.weight)
    }

    @Test
    @Tag("R-SIM-06")
    fun `catch-up starts losing weight and accumulating damage only after each need reaches zero`() {
        control.values = mapOf(needId("hunger") to 2.0, needId("thirst") to 4.5)
        module.onSimulate(turn(elapsed = 72_000, catchUp = true))
        assertTrue(control.hits.isEmpty())
        assertEquals(1.0 - 0.2 / 48, control.weight, 1e-9)
        module.onSimulate(turn(elapsed = 18_000))
        assertEquals(1.0 to "dehydration", control.hits.single())
    }

    @Test
    @Tag("R-SIM-06")
    fun `dehydration replaces starvation only during the overlap`() {
        control.weight = 0.5
        control.values = mapOf(needId("hunger") to 0.0, needId("thirst") to 6.0)
        module.onSimulate(turn(elapsed = 144_000, catchUp = true))
        assertEquals(3.0 to "dehydration", control.hits.singleOrNull())
    }

    @Test
    @Tag("R-SIM-06")
    fun `a catch-up over n ticks equals n ticks through the module`() {
        module.onEnable(SNAPSHOT)
        val ticks = 2_000
        control.values = mapOf(NamespacedId.of("hunger") to 90.0)
        module.onSimulate(turn(elapsed = ticks.toLong(), catchUp = true))
        val once = control.values
        control.values = mapOf(NamespacedId.of("hunger") to 90.0)
        repeat(ticks) { module.onSimulate(turn()) }
        assertEquals(once.getValue(NamespacedId.of("hunger")), control.values.getValue(NamespacedId.of("hunger")), 1e-9)
    }

    @Test
    @Tag("R-NEED-01")
    fun `a running animal loses needs faster than a resting one`() {
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 100.0)
        module.onSimulate(turn(elapsed = 72_000, speed = 0.5))
        val running = control.values.getValue(NamespacedId.of("hunger"))
        control.values = mapOf(NamespacedId.of("hunger") to 100.0)
        module.onSimulate(turn(elapsed = 72_000))
        val resting = control.values.getValue(NamespacedId.of("hunger"))
        assertTrue(running < resting)
    }

    @Test
    @Tag("R-NEED-01")
    fun `a species without needs and an unknown species are left alone`() {
        module.onEnable(SNAPSHOT)
        module.onSimulate(SimulationTurn(TestAnimal(NamespacedId.of("lost")), dev.roxandi.manimals.api.Lod.FULL, 10))
        val plain = species(emptyMap(), id = "stone")
        val fake = FakeServices(mapOf(NamespacedId.of("stone") to plain), control)
        NeedsModule(fake)
            .also { it.onEnable(SNAPSHOT) }
            .onSimulate(SimulationTurn(TestAnimal(NamespacedId.of("stone")), dev.roxandi.manimals.api.Lod.FULL, 10))
        assertTrue(control.values.isEmpty())
    }

    @Test
    @Tag("R-PRE-01")
    fun `the preset of config yml changes only the multipliers`(
        @TempDir dir: Path,
    ) {
        Files.writeString(dir.resolve("config.yml"), "needs: { preset: hardcore }\n")
        val module = NeedsModule(services, dir)
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 100.0)
        module.onSimulate(turn(elapsed = 72_000))
        assertEquals(92.0, control.values.getValue(NamespacedId.of("hunger")), 1e-9)
        assertEquals(1.0, control.weight)
    }

    @Test
    @Tag("R-PRE-01")
    fun `a reload reads the config again`(
        @TempDir dir: Path,
    ) {
        Files.writeString(dir.resolve("config.yml"), "needs: { preset: light }\n")
        val module = NeedsModule(services, dir)
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 100.0)
        module.onSimulate(turn(elapsed = 72_000))
        assertEquals(98.0, control.values.getValue(NamespacedId.of("hunger")), 1e-9)
        Files.writeString(dir.resolve("config.yml"), "needs: { preset: medium }\n")
        module.onReload(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 100.0)
        module.onSimulate(turn(elapsed = 72_000))
        assertEquals(96.0, control.values.getValue(NamespacedId.of("hunger")), 1e-9)
    }

    @Test
    @Tag("R-PRE-01")
    fun `a preset of the server directory wins over the one in the jar`(
        @TempDir dir: Path,
    ) {
        Files.createDirectories(dir.resolve("presets"))
        Files.writeString(dir.resolve("presets/hardcore.yml"), "decay: 3.0\n")
        Files.writeString(dir.resolve("config.yml"), "needs: { preset: hardcore }\n")
        val module = NeedsModule(services, dir)
        module.onEnable(SNAPSHOT)
        control.values = mapOf(NamespacedId.of("hunger") to 100.0)
        module.onSimulate(turn(elapsed = 72_000))
        assertEquals(88.0, control.values.getValue(NamespacedId.of("hunger")), 1e-9)
    }
}
