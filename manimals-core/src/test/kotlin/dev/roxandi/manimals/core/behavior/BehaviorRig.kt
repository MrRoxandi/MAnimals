@file:Suppress("StringShouldBeRawString")

package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.Appearance
import dev.roxandi.manimals.core.animal.BodyListener
import dev.roxandi.manimals.core.animal.BodyWorld
import dev.roxandi.manimals.core.animal.CoreControl
import dev.roxandi.manimals.core.animal.CoreSpawner
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.content.ContentFile
import dev.roxandi.manimals.core.content.ContentLoader
import dev.roxandi.manimals.core.content.ContentSource
import dev.roxandi.manimals.core.content.FileOrigin
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.content.ModuleFiles
import dev.roxandi.manimals.core.content.Tags
import dev.roxandi.manimals.core.feeding.Feeding
import dev.roxandi.manimals.core.feeding.FeedingSettings
import dev.roxandi.manimals.core.placeholder.UnknownPlaceholders
import dev.roxandi.manimals.core.products.ProductDelivery
import dev.roxandi.manimals.core.products.ProductListener
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.simulation.LodSettings
import dev.roxandi.manimals.core.simulation.SimulationSettings
import dev.roxandi.manimals.core.species.SpeciesCompiler
import dev.roxandi.manimals.core.species.registerSpecies
import dev.roxandi.manimals.core.stations.StationListener
import dev.roxandi.manimals.core.stations.StationSettings
import dev.roxandi.manimals.core.stations.Stations
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock
import dev.roxandi.quill.core.SchemaRegistry
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.ArrayDeque

internal enum class Context { SERVER, ENTITY, REGION, ASYNC }

/** Runs everything at once and remembers on which kind of thread it would run. */
internal class ThreadsOfTest : AnimalScheduler {
    private val contexts = ArrayDeque<Context>()

    val context: Context get() = contexts.peek() ?: Context.SERVER

    private fun run(
        context: Context,
        task: () -> Unit,
    ) {
        contexts.push(context)
        try {
            task()
        } finally {
            contexts.pop()
        }
    }

    var beforeCompletion: () -> Unit = {}

    override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) {
        if (context == Context.ASYNC) run(Context.ENTITY, beforeCompletion)
        run(Context.ENTITY, task)
    }

    override fun runOnEntityLater(
        entity: Entity,
        delay: Long,
        task: () -> Unit,
    ) = run(Context.ENTITY, task)

    override fun runAtRegion(
        location: Location,
        task: () -> Unit,
    ) = run(Context.REGION, task)

    var beforeDecision: () -> Unit = {}

    override fun runAsync(task: () -> Unit) {
        beforeDecision()
        run(Context.ASYNC, task)
    }

    var global: (() -> Unit) -> Unit = { run(Context.SERVER, it) }

    override fun runGlobal(task: () -> Unit) = global(task)

    override fun runGlobalRepeating(
        period: Long,
        task: () -> Unit,
    ) = Unit
}

/** The world of the behaviors as a list of what was done to it, and the threads it was done on. */
@Suppress("TooManyFunctions")
internal class RecordedEffects(
    private val threads: ThreadsOfTest,
) : BehaviorEffects {
    val done = mutableListOf<String>()
    val contexts = mutableSetOf<Context>()
    val driven = mutableMapOf<Mob, Pair<() -> Boolean, () -> Unit>>()

    private fun record(what: String) {
        contexts += threads.context
        done += what
    }

    override fun sound(
        at: Location,
        sound: String,
        volume: Float,
        pitch: Float,
    ) = record("sound $sound $volume $pitch")

    override fun particles(
        at: Location,
        particle: String,
        count: Int,
    ): Boolean {
        record("particles $particle $count")
        return particle != "nothing"
    }

    override fun emote(
        entity: Entity,
        text: String,
        ticks: Long,
    ) = record("emote $text $ticks")

    override fun message(
        player: Player,
        text: String,
    ) = record("message ${player.name} $text")

    override fun actionbar(
        player: Player,
        text: String,
    ) = record("actionbar ${player.name} $text")

    var console: BehaviorEffects? = null

    override fun command(line: String) = console?.command(line) ?: record("command $line")

    override fun command(
        line: String,
        valid: () -> Boolean,
    ) = console?.command(line, valid) ?: super.command(line, valid)

    override fun walk(
        mob: Mob,
        to: Location,
        speed: Double,
    ) = record("walk ${to.blockX} ${to.blockZ} $speed")

    override fun halt(mob: Mob) = record("halt")

    override fun look(
        mob: Mob,
        at: Location,
    ) = record("look ${at.blockX} ${at.blockZ}")

    override fun push(
        entity: Entity,
        velocity: Vector,
    ) = record("push ${"%.1f %.1f %.1f".format(java.util.Locale.ROOT, velocity.x, velocity.y, velocity.z)}")

    override fun drive(
        mob: Mob,
        active: () -> Boolean,
        tick: () -> Unit,
    ): () -> Unit {
        driven[mob] = active to tick
        return { driven.remove(mob) }
    }

    /** One tick of the AI goals, as the server gives it to the mobs. */
    fun tickGoals() {
        driven.values.toList().forEach { (active, tick) -> if (active()) tick() }
    }
}

/** Species and behaviors from texts, a mock world and the animals in it. */
internal class BehaviorRig(
    private val files: MutableMap<String, String>,
    private val config: String? = null,
    moduleFiles: ModuleFiles? = null,
    compiledLegacy: Boolean = false,
    private val plugins: (String) -> Boolean = { false },
    private val placeholders: () -> PlaceholderProvider = { UnknownPlaceholders },
    /** The season and the temperature of the world; a test gives one as the bridge of RealisticSeasons does. */
    private val seasons: () -> SeasonProvider? = { null },
    /** What the regions allow; a test gives one as the bridge of WorldGuard does. */
    private val protection: () -> ProtectionProvider? = { null },
) : AutoCloseable {
    var herd: dev.roxandi.manimals.api.Herd? = null
    var homes: dev.roxandi.manimals.api.Homes? = null
    val modules = mutableListOf<AnimalModule>()
    var lod = LodSettings(fullRadius = Double.POSITIVE_INFINITY)
    val mock: ServerMock = MockBukkit.mock()
    val world = BodyWorld(mock).also(mock::addWorld)
    val clock = VirtualClock(1_000)
    val threads = ThreadsOfTest()
    val effects = RecordedEffects(threads)
    val models = FakeModelBackend()
    val logs = mutableListOf<String>()
    val registries = CoreRegistries()
    private val codec = IndividualCodec()

    private val loader =
        ContentLoader(
            sources =
                listOf(
                    ContentSource {
                        files.map { (path, text) ->
                            val name = path.substringAfter('/').removeSuffix(".yml")
                            ContentFile(path.substringBefore('/'), name, text, FileOrigin.SERVER)
                        }
                    },
                ),
            schemas = SchemaRegistry(GAME_VALUES, hasFeature = { false }).apply { registerSpecies() },
            compiler = SpeciesCompiler(plugins),
            config = { config },
            modules = moduleFiles,
            behaviors =
                BehaviorContent(
                    { inert, hasPlugin -> coreBehaviorRegistries(registries.behaviorStates, inert, hasPlugin) },
                    clock,
                    plugins,
                    { null },
                ) { logs += it },
            items = registries.itemProviders,
        )

    private val service =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = loader.snapshot()?.species?.get(id)

            override fun all(): Collection<CompiledSpecies> =
                loader
                    .snapshot()
                    ?.species
                    ?.values
                    .orEmpty()
        }

    /** The owner and the trust of every animal of the rig; null for a wild one. */
    var bond: (org.bukkit.entity.Entity) -> Bond? = { null }

    val behaviors =
        Behaviors(
            content = { loader.snapshot()?.behaviors.orEmpty() },
            stageContent = { loader.snapshot()?.stageBehaviors.orEmpty() },
            settings = { loader.snapshot()?.behavior ?: BehaviorSettings() },
            states = registries.behaviorStates,
            clock = clock,
            scheduler = threads,
            effects = effects,
            items = { registries.itemProviders },
            tags = { loader.snapshot()?.tags ?: Tags() },
            placeholders = placeholders,
            feeding = { feeding.takeIf { feedingEnabled } },
            stations = { stations },
            seasons = seasons,
            protection = protection,
            crops = { registries.cropProviders.all().firstOrNull() },
            bond = { bond(it) },
            herd = { herd },
            homes = { homes },
        ) { logs += it }

    /** R-STN-01: the stations of the test world; a test registers its types and places the blocks. */
    val stations: Stations =
        Stations({ registries.stations }, { loader.snapshot()?.stations ?: StationSettings() }) { logs += it }

    val binder =
        AnimalBinder(
            species = service,
            codec = codec,
            goals = { _, _ -> },
            clock = clock,
            scheduler = threads,
            flushPeriod = { 600 },
            log = { logs += it },
            appearance = Appearance({ models }) { logs += it },
            behaviors = behaviors,
            modules = { modules },
            profiles = {
                val policies = loader.snapshot()?.profiles.orEmpty()
                if (compiledLegacy) policies else policies + ("legacy" to dev.roxandi.manimals.api.AnimalProfile.LEGACY)
            },
            // The tests run the animals at full detail; the levels have their own tests (LodTest).
            simulation = { SimulationSettings(lod = lod) },
            // No real time: a slow machine must not pass an animal over the tick budget it does not measure.
            onTurn = { body, elapsed -> stations.simulate(body, elapsed) },
            nanos = { 0L },
        )

    private val spawner =
        CoreSpawner(service, codec, SeededRandom(1), admitCarrier = { _, _, _ -> true }) { logs += it }

    /** The feeding of the animals, kept by the core for the listener and the goals. */
    var feedingEnabled = true
    val feeding: Feeding =
        Feeding(
            animals = binder,
            species = service,
            items = { registries.itemProviders },
            tags = { loader.snapshot()?.tags ?: Tags() },
            settings = { loader.snapshot()?.feeding ?: FeedingSettings() },
            control = { control },
        )

    private val control: CoreControl =
        CoreControl(binder, behaviors, delivery = ProductDelivery(binder, registries.itemProviders, stations) {})

    /** What the modules do with a click of a tool (R-PRD-03); a test sets it. */
    var offer: (Animal, Player, ItemStack) -> Boolean = { _, _, _ -> false }

    /** The values of the animals as a module changes them. */
    fun control(): CoreControl = control

    init {
        val plugin = MockBukkit.createMockPlugin("MAnimals")
        mock.pluginManager.registerEvents(BodyListener(binder), plugin)
        mock.pluginManager.registerEvents(BehaviorListener(behaviors, feeding), plugin)
        mock.pluginManager.registerEvents(StationListener(stations) { StationSettings() }, plugin)
        mock.pluginManager.registerEvents(ProductListener(binder) { a, p, i -> offer(a, p, i) }, plugin)
    }

    fun load(): LoadReport = loader.reload()

    /** A new load of [files], applied to the animals. */
    fun reload(changed: Map<String, String>): LoadReport {
        files.putAll(changed)
        return loader.reload().also { binder.refresh() }
    }

    fun spawn(
        species: String,
        x: Double = 0.0,
        z: Double = 0.0,
    ): Mob =
        checkNotNull(spawner.spawn(NamespacedId.of(species), Location(world, x, 5.0, z))).let { animal ->
            world.entities.filterIsInstance<Mob>().first { binder.get(it)?.id == animal.id }
        }

    // The server ticks of the rig; the levels of detail count them.
    private var serverTick = 0L

    /** [ticks] server ticks of the animals. */
    fun run(ticks: Int = 5) {
        repeat(ticks) {
            clock.advanceTicks(1)
            binder.think(++serverTick)
        }
    }

    fun state(
        body: Mob,
        region: String = "activity",
    ): String? =
        checkNotNull(behaviors.brain(body))
            .snapshot()
            .regions[region]
            ?.last()
            ?.path

    fun behavior(species: String) = checkNotNull(loader.snapshot()?.behaviors?.get(NamespacedId.of(species)))

    /** The compiled species of the current content. */
    fun compiled(species: String): CompiledSpecies = checkNotNull(service.get(NamespacedId.of(species)))

    /** The tags of the current content, as the behaviors see them. */
    val tags: Tags? get() = loader.snapshot()?.tags

    override fun close() {
        MockBukkit.unmock()
    }
}

/** A species of horses whose behavior is [behavior], the text under `regions:` and the like. */
internal fun horse(
    behavior: String,
    extra: String = "",
): String =
    "body: { type: HORSE, movement: ground }\n" + extra + "\nbehavior:\n" +
        behavior.trimIndent().prependIndent("  ")
