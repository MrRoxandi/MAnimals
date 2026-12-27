package dev.roxandi.manimals.core

import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalMemory
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CALM
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Genetics
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModelReadiness
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.NavigationMetrics
import dev.roxandi.manimals.api.Navigator
import dev.roxandi.manimals.api.Pedigree
import dev.roxandi.manimals.api.Populations
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.core.animal.ANIMATION_PERIOD
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.Appearance
import dev.roxandi.manimals.core.animal.BodyListener
import dev.roxandi.manimals.core.animal.CarrierAdmission
import dev.roxandi.manimals.core.animal.CompanionBodies
import dev.roxandi.manimals.core.animal.CoreCompanions
import dev.roxandi.manimals.core.animal.CoreControl
import dev.roxandi.manimals.core.animal.CoreSpawner
import dev.roxandi.manimals.core.animal.DeathHandler
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.animal.ModelAccess
import dev.roxandi.manimals.core.animal.PaperGoalController
import dev.roxandi.manimals.core.animal.modelId
import dev.roxandi.manimals.core.behavior.BehaviorContent
import dev.roxandi.manimals.core.behavior.BehaviorEffects
import dev.roxandi.manimals.core.behavior.BehaviorListener
import dev.roxandi.manimals.core.behavior.BehaviorSettings
import dev.roxandi.manimals.core.behavior.Behaviors
import dev.roxandi.manimals.core.behavior.Bond
import dev.roxandi.manimals.core.behavior.Brain
import dev.roxandi.manimals.core.behavior.CarrierPaths
import dev.roxandi.manimals.core.behavior.GridNavigator
import dev.roxandi.manimals.core.behavior.PaperEffects
import dev.roxandi.manimals.core.behavior.coreBehaviorRegistries
import dev.roxandi.manimals.core.behavior.fromHand
import dev.roxandi.manimals.core.command.DebugTags
import dev.roxandi.manimals.core.command.InspectFormat
import dev.roxandi.manimals.core.command.InspectView
import dev.roxandi.manimals.core.command.Nameplates
import dev.roxandi.manimals.core.content.BuiltinContentSource
import dev.roxandi.manimals.core.content.ContentLoader
import dev.roxandi.manimals.core.content.CoreSnapshot
import dev.roxandi.manimals.core.content.CosmeticTuning
import dev.roxandi.manimals.core.content.DEFAULT_FLUSH_PERIOD
import dev.roxandi.manimals.core.content.DevMode
import dev.roxandi.manimals.core.content.DirectoryContentSource
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.content.ModuleFiles
import dev.roxandi.manimals.core.content.Tags
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.core.db.DatabaseSettings
import dev.roxandi.manimals.core.db.SqlOwnerIndex
import dev.roxandi.manimals.core.db.SqlPedigree
import dev.roxandi.manimals.core.db.SqlStoredAnimals
import dev.roxandi.manimals.core.feeding.Feeding
import dev.roxandi.manimals.core.feeding.FeedingSettings
import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.manimals.core.module.ModuleRegistry
import dev.roxandi.manimals.core.placeholder.CORE_ID
import dev.roxandi.manimals.core.placeholder.CorePlaceholders
import dev.roxandi.manimals.core.placeholder.UnknownPlaceholders
import dev.roxandi.manimals.core.population.PopulationDirector
import dev.roxandi.manimals.core.products.ProductDelivery
import dev.roxandi.manimals.core.products.ProductListener
import dev.roxandi.manimals.core.protection.ProtectionListener
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.scheduler.FoliaScheduler
import dev.roxandi.manimals.core.scheduler.PaperScheduler
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.core.simulation.SimulationSettings
import dev.roxandi.manimals.core.species.SpeciesCompiler
import dev.roxandi.manimals.core.species.registerSpecies
import dev.roxandi.manimals.core.stations.StationListener
import dev.roxandi.manimals.core.stations.StationSettings
import dev.roxandi.manimals.core.stations.Stations
import dev.roxandi.manimals.core.time.ClockFile
import dev.roxandi.manimals.core.time.Phase
import dev.roxandi.manimals.core.time.RuntimeTimings
import dev.roxandi.manimals.core.time.ServerGameClock
import dev.roxandi.manimals.core.time.measure
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.emotion.EmotionState
import dev.roxandi.manimals.engine.emotion.Emotions
import dev.roxandi.manimals.engine.emotion.MoodSettings
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.engine.time.GameClock
import dev.roxandi.quill.core.SchemaRegistry
import dev.roxandi.quill.core.Severity
import kotlinx.coroutines.SupervisorJob
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.readText

/**
 * The runtime of the plugin: it registers the modules, freezes their registries, loads the content into an atomic
 * snapshot, and gives the modules their ticks. The plugin entry point only forwards the lifecycle here.
 */
@Suppress("TooManyFunctions")
public class MAnimalsCore(
    private val plugin: Plugin,
    internal val contentRoot: Path = plugin.dataFolder.toPath(),
    random: RandomSource = SeededRandom(UUID.randomUUID().mostSignificantBits),
    goals: GoalController = PaperGoalController { plugin.server.mobGoals },
    effects: BehaviorEffects? = null,
    private val log: (String) -> Unit = { message -> plugin.logger.info(message) },
) : MAnimals {
    private val gameClock = ServerGameClock()

    private val clockFile = ClockFile(contentRoot.resolve("data/game-time"), log)
    private val tuning = CosmeticTuning(contentRoot)

    private var clockLoaded = false

    /** The game time of the animals; it moves with the server ticks and survives a restart. */
    public val clock: GameClock get() = gameClock

    /** How many game ticks one server tick gives; `/ma time` changes it. */
    public val timeScale: Double get() = gameClock.timeScale

    /** Sets how fast the game time runs; 0 stops it. */
    public fun timeScale(value: Double) {
        gameClock.timeScale(value)
    }

    /** The only way the runtime reaches the world's threads. */
    private val jobs = SupervisorJob()
    private val startupVisitors = mutableListOf<(Entity) -> Unit>()
    public val scheduler: AnimalScheduler =
        if (regionized) FoliaScheduler(plugin, jobs) else PaperScheduler(plugin, jobs)
    private val devMode = DevMode(contentRoot, scheduler, log)

    /** The registries the modules fill in [onLoad]. */
    public val registries: CoreRegistries = CoreRegistries(log)

    /** The modules and their load order. */
    public val modules: ModuleRegistry = ModuleRegistry(log)

    public val moduleFiles: ModuleFiles = ModuleFiles(contentRoot, log)

    private val hasPlugin: (String) -> Boolean = { name ->
        moduleFiles.enabled("bridge-${name.lowercase()}") && plugin.server.pluginManager.getPlugin(name) != null
    }

    internal val schemas: SchemaRegistry =
        SchemaRegistry(GAME_VALUES, hasPlugin)
            .apply { registerSpecies() }

    // What the regions allow, or null without a protection bridge: then everything is allowed (R-BRG-04).
    private val protectionProvider: () -> ProtectionProvider? = { registries.protectionProviders.all().lastOrNull() }

    // The season of a world, or null when no bridge brought one (R-BRG-02); asked on the thread of the world.
    private val seasons: () -> SeasonProvider? = { registries.seasonProviders.all().lastOrNull() }

    /** The text of `config.yml`, or null when there is none; its constants go into templates. */
    private val configText: () -> String? = {
        val file = contentRoot.resolve("config.yml")
        if (Files.isRegularFile(file)) file.readText() else null
    }

    private val loader: ContentLoader =
        ContentLoader(
            sources = listOf(BuiltinContentSource(), DirectoryContentSource(contentRoot)),
            dataRoot = contentRoot,
            modules = moduleFiles,
            implementations = modules,
            plugins = {
                plugin.server.pluginManager.plugins
                    .filter { it.isEnabled || it == plugin }
                    .associate { it.name to it.pluginMeta.version }
            },
            backend = { models() },
            schemas = schemas,
            compiler = SpeciesCompiler(hasPlugin),
            config = configText,
            items = registries.itemProviders,
            log = log,
            behaviors =
                BehaviorContent(
                    { inert, hasPlugin -> coreBehaviorRegistries(registries.behaviorStates, inert, hasPlugin) },
                    gameClock,
                    hasPlugin,
                    ::modelAnimations,
                    needs = if (moduleFiles.enabled("needs")) ({ registries.needs.all().map { it.id.path } }) else null,
                    log = log,
                ).takeIf { moduleFiles.enabled("behavior") },
        )

    private val speciesService: Species =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = snapshot()?.species?.get(id)

            override fun all(): Collection<CompiledSpecies> = snapshot()?.species?.values.orEmpty()
        }

    private val codec = IndividualCodec()

    /** The text for players in the languages of the content; English until the first load. */
    @Volatile
    private var localizationValue: Localization = Localization.builtin(log)

    /** The text for players, `/ma` and the behaviors use it. */
    public val localization: Localization get() = localizationValue

    internal val access =
        ModelAccess(plugin, speciesService) { (snapshot()?.simulation ?: SimulationSettings()).lod.simpleRadius }

    /** A new backend generation invalidates previous viewer evidence. Null while reloading. */
    public var models: ModelBackend?
        get() = access.backend
        set(value) = access.replace(value)

    public override fun modelReadiness(): ModelReadiness = access

    /** The database of the pedigree and life journal, open from enable to disable (P3-03). */
    @Volatile
    private var databaseValue: Database? = null

    @Volatile
    private var pedigreeValue: Pedigree? = null
    private var ownerIndexValue: dev.roxandi.manimals.api.OwnerIndex? = null
    private var storedValue: dev.roxandi.manimals.api.StoredAnimals? = null
    public var companionBodies: CompanionBodies = object : CompanionBodies {}

    /** R-STN-01…03: the stations of the world by chunk, their inventories being read on the thread of the animal. */
    private val stations: Stations =
        Stations({ registries.stations }, { snapshot()?.stations ?: StationSettings() }, log)

    public val timings: RuntimeTimings = RuntimeTimings()
    private val paths = CarrierPaths(this, timings)
    public val steeringSteps: Long get() = paths.steeringSteps

    override fun navigation(): NavigationMetrics = paths.metrics()

    override fun navigator(navigator: Navigator?) {
        paths.navigator = navigator ?: GridNavigator
    }

    internal fun behaviorPlaceholders() =
        registries.placeholderProviders.get(NamespacedId.of("placeholderapi"))
            ?: registries.placeholderProviders.get(CORE_ID)
            ?: UnknownPlaceholders

    private val behaviors =
        Behaviors(
            content = { snapshot()?.behaviors.orEmpty() },
            stageContent = { snapshot()?.stageBehaviors.orEmpty() },
            settings = { snapshot()?.behavior ?: BehaviorSettings() },
            states = registries.behaviorStates,
            clock = gameClock,
            scheduler = scheduler,
            items = { registries.itemProviders },
            tags = { snapshot()?.tags ?: Tags() },
            effects =
                effects
                    ?: PaperEffects(plugin, scheduler, { snapshot()?.behavior ?: BehaviorSettings() }) { text, player ->
                        localizationValue.find(text, player) ?: text
                    }.also { it.paths = paths },
            placeholders = ::behaviorPlaceholders,
            feeding = { feeding.takeIf { moduleFiles.enabled("feeding") } },
            stations = { stations.takeIf { moduleFiles.enabled("stations") } },
            seasons = seasons,
            protection = protectionProvider,
            crops = { registries.cropProviders.all().firstOrNull() },
            bond = ::bondOf,
            homes = ::homes,
            herd = { modules.get(NamespacedId.of("herd")) as? dev.roxandi.manimals.api.Herd },
            log = log,
        ).also { it.timings = timings }

    private val axes: () -> Collection<String> = {
        if (!moduleFiles.enabled("personality")) {
            emptyList()
        } else {
            registries.personalityAxes
                .all()
                .map { it.id.path }
                .ifEmpty { Personality.AXES }
        }
    }

    public var isStoring: (UUID) -> Boolean = { false }

    private val binder =
        AnimalBinder(
            species = speciesService,
            codec = codec,
            goals = goals,
            clock = gameClock,
            scheduler = scheduler,
            flushPeriod = { snapshot()?.flushPeriod ?: DEFAULT_FLUSH_PERIOD },
            log = log,
            mood = { snapshot()?.behavior?.mood ?: MoodSettings() },
            appearance =
                Appearance({ models }, { snapshot()?.animation ?: AnimationSettings() }, log).also {
                    it.access = access
                },
            behaviors = behaviors.takeIf { moduleFiles.enabled("behavior") },
            enabled = moduleFiles::enabled,
            profiles = { snapshot()?.profiles.orEmpty() },
            storing = { isStoring(it) },
            simulation = { snapshot()?.simulation ?: SimulationSettings() },
            modules = { modules.all() },
            axes = axes,
            onTurn = { body, elapsed -> if (moduleFiles.enabled("stations")) stations.simulate(body, elapsed) },
            onUnbind = { body -> stations.forget(body.uniqueId) },
            protectionTicks = { snapshot()?.behavior?.threatMemory ?: BehaviorSettings().threatMemory },
            claimRetirement = { id, claim -> databaseValue?.claimRetirement(id, claim) == true },
            recorded = { id ->
                val index = ownerIndexValue
                val ownerSafe = index != null && index.available() && index.get(id) == null
                !ownerSafe || pedigreeValue?.journal(id, 1)?.isEmpty() != true
            },
            seasonOf = { body -> timings.measure(Phase.PROVIDER) { seasons()?.season(body.world)?.lowercase() } },
        ).also { it.timings = timings }

    internal val carriers = CarrierAdmission(binder, speciesService, access, log)
    private val spawnerService =
        CoreSpawner(
            speciesService,
            codec,
            random,
            { snapshot()?.behavior?.mood ?: MoodSettings() },
            axes,
            { binder.bind(it) },
            binder.policies,
            carriers::admit,
            log,
        )

    private val population =
        PopulationDirector(plugin.server, this, scheduler, binder, spawnerService, random, log).also {
            behaviors.population(it, paths)
        }

    override fun populations(): Populations = population

    /** Materialize a new copy only. A reconciled world body bypasses admission. */
    public fun spawnStored(
        body: Entity,
        at: Location,
    ): Boolean = carriers.spawnStored(body, at)

    private val control: CoreControl =
        CoreControl(
            binder,
            behaviors,
            { animal -> (animal as? Individual)?.let(::moodOf) ?: CALM },
            ProductDelivery(binder, registries.itemProviders, stations, log),
            { location ->
                if (!regionized || plugin.server.isOwnedByCurrentRegion(location)) {
                    stations.stationAt(location.block)?.type?.id
                } else {
                    null
                }
            },
            needsEnabled = moduleFiles.enabled("needs"),
        )

    /** The text of `lang/` for the card and for anything else a module shows (R-CFG-14). */
    private val texts: Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ): String = localizationValue.line(key, player, values)
        }

    public var onTreat: (dev.roxandi.manimals.api.Animal, UUID) -> Unit = { _, _ -> }

    public fun isFood(
        species: CompiledSpecies,
        stack: ItemStack,
    ): Boolean = moduleFiles.enabled("feeding") && feeding.food(species, stack) != null

    /** A routed feed uses the regular diet, callbacks and hand consumption. */
    public fun feedFromHand(
        body: org.bukkit.entity.Mob,
        player: org.bukkit.entity.Player,
    ): Boolean = moduleFiles.enabled("feeding") && feeding.fromHand(body, player)

    /** R-PRD-01 and R-PRD-02: what the animals eat, from the tags and the item providers of the content. */
    private val feeding: Feeding =
        Feeding(
            animals = binder,
            species = speciesService,
            items = { registries.itemProviders },
            tags = { snapshot()?.tags ?: Tags() },
            settings = { snapshot()?.feeding ?: FeedingSettings() },
            control = { control },
            grown = { animal, food ->
                binder.growOnFeed(animal, food.favorite)
                riding()?.fed(animal)
            },
            remembered = { animal, player ->
                val memory = modules.get(NamespacedId.of("rp-memory")) as? AnimalMemory
                memory?.fed(animal, player)
            },
            treated = { animal, player -> onTreat(animal, player) },
        )

    /** Every accepted hand feeding, before the favourite-only [onTreat] callback. */
    public var onHandFeed: (dev.roxandi.manimals.api.Animal, UUID) -> Unit by feeding::onHandFeed

    private val deaths =
        DeathHandler(
            binder,
            speciesService,
            registries.itemProviders,
            { registries.lootProviders.all() },
            { plugin.server.pluginManager.callEvent(it) },
        )

    private val placeholders =
        CorePlaceholders(binder::tracked, binder::get, ::moodOf, stamina = { riding()?.stamina(it) })

    // The leading emotion of an animal (R-EMO-02); an axis that was not rolled is the middle of the scale.
    private fun moodOf(data: Individual): String =
        if (!moduleFiles.enabled("emotions")) {
            CALM
        } else {
            Emotions(snapshot()?.behavior?.mood ?: MoodSettings()).leading(
                EmotionState(data.emotions, data.emotionsAt),
                data.personality["bravery"] ?: MOOD_MIDDLE,
                gameClock.tick,
            )
        }

    private val debugTags =
        DebugTags(plugin.server, scheduler, lines = { entity -> inspectView(entity)?.let(InspectFormat::tag) })

    // The nameplate of P2-08; the text is the same for every player, so it is the fallback language.
    private val nameplates =
        Nameplates(
            plugin.server,
            scheduler,
            radius = { cardSettings().tagRadius },
            rows = ::cardRows,
            isDebug = debugTags::isOn,
        )

    /** `card` of `config.yml`; the defaults when nothing was loaded. */
    private fun cardSettings(): CardSettings = snapshot()?.card ?: CardSettings()

    // The name, the mood icon and the hunger bar of an animal; null when the card is off or it is not an animal.
    private fun cardRows(entity: Entity): List<String>? {
        val data = binder.get(entity)?.takeIf { cardSettings().tags && it.profile.allows("card") } ?: return null
        val label = speciesService.get(data.species)?.name ?: data.species.path
        val name = localization.find(label, locale = null) ?: label
        val hunger = data.needs[NamespacedId.of(HUNGER)] ?: FULL_SATISFACTION
        val segments = (hunger / FULL_SATISFACTION * BAR_SEGMENTS).toInt().coerceIn(0, BAR_SEGMENTS)
        val bar = bar(segments)
        val icon =
            localization.find("card.tag.mood.${moodOf(data)}", locale = null)
                ?: localization.line("card.tag.mood.other", locale = null)
        return listOf(
            localization.line("card.tag.name", locale = null, values = mapOf("name" to name)),
            localization.line("card.tag.line", locale = null, values = mapOf("icon" to icon, "bar" to bar)),
        )
    }

    private fun bar(filled: Int): String =
        localization.line("card.tag.bar.full", locale = null).repeat(filled) +
            localization.line("card.tag.bar.empty", locale = null).repeat(BAR_SEGMENTS - filled)

    /** The snapshot in use, or null before the first successful load. */
    public fun snapshot(): CoreSnapshot? = loader.snapshot()

    // Server ticks, not game ticks: a stopped or fast game clock must not move the periodic tasks.
    private var serverTicks: Long = 0

    /**
     * One server tick: the game clock moves by its scale, the animals decide, and the periodic work follows
     * [serverTicks]. The lambdas let a test see when each task runs.
     */
    internal fun runServerTick(
        animate: () -> Unit = { binder.animate() },
        debug: () -> Unit = {
            debugTags.tick()
            if (moduleFiles.enabled("card")) nameplates.tick()
        },
        save: () -> Unit = { clockFile.save(gameClock.tick) },
    ): Unit =
        timings.measure(Phase.TICK) {
            serverTicks++
            paths.advance(serverTicks, behaviors.steeringTurns())
            gameClock.advance()
            timings.measure(Phase.SIMULATION) { binder.think(serverTicks) }
            if (!scheduler.independentRegions) {
                behaviors.steerSimple { !isStoring(it) && binder.companionLifecycle?.busy(it) != true }
            }
            if (!scheduler.independentRegions &&
                serverTicks % ANIMATION_PERIOD == 0L
            ) {
                timings.measure(Phase.ANIMATION, animate)
            }
            if (serverTicks % DEBUG_PERIOD == 0L) timings.measure(Phase.DEBUG, debug)
            if (serverTicks % CLOCK_SAVE_PERIOD == 0L) timings.measure(Phase.SAVE, save)
            timings.measure(Phase.POPULATION) { population.tick() }
        }

    /** The revision of the snapshot in use, or 0 before the first successful load. */
    public val revision: Long get() = snapshot()?.revision ?: 0

    /** Registers [modules], calls their `onLoad` in dependency order and freezes the registries. */
    public fun onLoad(modules: List<AnimalModule>) {
        loadBuiltins(modules)
        freeze()
    }

    /** Paper loads dependent plugins after this step. Their registrations close before the first content load. */
    public fun loadBuiltins(modules: List<AnimalModule>) {
        registries.placeholders.register(placeholders)
        registries.placeholderProviders.register(UnknownPlaceholders)
        modules.forEach(this.modules::register)
        val ordered = this.modules.resolve(moduleFiles.disabled(modules))
        ordered.forEach { it.onLoad(registries) }
        this.modules.loaded(ordered)
    }

    private fun freeze() {
        modules.freeze()
        registries.freeze()
    }

    /** Modules register during enable so bodies and dropped eggs share a single pass over preloaded chunks. */
    public fun onPreloaded(visit: (Entity) -> Unit) {
        startupVisitors += visit
    }

    /** A failed first load must not redirect persistent writes to the default SQLite file. */
    public fun onEnable() {
        freeze()
        gameClock.advance(clockFile.load())
        clockLoaded = true
        val report = loader.reload()
        log(report.summary("load", revision))
        val snapshot =
            checkNotNull(report.snapshot) { "Invalid MAnimals content; correct the errors above and restart" }
        localizationValue = Localization.of(snapshot.files, log)
        access.configure(snapshot.modelPackId)
        plugin.server.pluginManager.registerEvents(access, plugin)
        openDatabase(snapshot.db)
        // Register the dismissal guard before modules can consume a LOWEST interaction.
        databaseValue?.let { db ->
            val pets = CoreCompanions(this, binder, spawnerService, db, plugin, log)
            binder.companionLifecycle = pets
            plugin.server.pluginManager.registerEvents(pets, plugin)
        }
        population.enable(plugin, snapshot.populations)
        modules.all().forEach { it.onEnable(snapshot) }
        plugin.server.pluginManager.registerEvents(BodyListener(binder, deaths), plugin)
        if (moduleFiles.enabled("behavior") || moduleFiles.enabled("feeding")) {
            val food = feeding.takeIf { moduleFiles.enabled("feeding") }
            plugin.server.pluginManager.registerEvents(BehaviorListener(behaviors, food), plugin)
        }
        plugin.server.pluginManager.registerEvents(
            ProtectionListener(protectionProvider, { binder.get(it) != null }, { species().all() }),
            plugin,
        )
        plugin.server.pluginManager.registerEvents(
            ProductListener(binder) { animal, player, item ->
                modules.all().any {
                    binder.current(animal)?.allows(it.id.value) == true && it.onInteract(animal, player, item)
                }
            },
            plugin,
        )
        if (moduleFiles.enabled("stations")) {
            val listener = StationListener(stations) { snapshot()?.stations ?: StationSettings() }
            plugin.server.pluginManager.registerEvents(listener, plugin)
        }
        // The animals of chunks that were loaded before the plugin listened.
        val visitors = startupVisitors.toList()
        startupVisitors.clear()
        scheduler.forEachLoaded { entity ->
            visitors.forEach { it(entity) }
            binder.bind(entity)
        }
        // The tick starts last: no turn runs on settings that the content has not given yet.
        scheduler.runGlobalRepeating(1) { runServerTick() }
        devMode.configure(snapshot.devMode) { reload() }
    }

    /**
     * Builds a new snapshot and tells the modules about it; on an error the old snapshot stays and the modules are
     * not reloaded.
     */
    public fun reload(): LoadReport = publish(loader.reload())

    internal fun packs() = loader.packs

    internal fun togglePack(
        id: String,
        enabled: Boolean,
    ): LoadReport = publish(loader.toggle(id, enabled))

    private fun publish(report: LoadReport): LoadReport {
        log(report.summary("reload", revision))
        report.snapshot?.let { snapshot ->
            localizationValue = Localization.of(snapshot.files, log)
            access.configure(snapshot.modelPackId)
            population.configure(snapshot.populations)
            binder.refresh()
            modules.all().forEach { it.onReload(snapshot) }
            devMode.configure(snapshot.devMode) { reload() }
        }
        return report
    }

    /** Invalidate model evidence and redraw in bounded batches after a backend reload. */
    public val redraw: () -> Unit get() = { synchronized(access) { access.replace(models) } }

    /** Runs the pipeline without publishing anything; used by `/ma validate`. */
    public fun validate(): LoadReport = loader.validate()

    internal fun tune(args: List<String>): Boolean {
        if (args.size != TUNE_ARGS || args.first() != "tune") return false
        val cosmetic = cosmeticCatalog()[args[1]]
        val spec = species().all().firstOrNull { it.id.path == args[2] }
        val valid = cosmetic != null && spec != null && cosmetic.slot in spec.cosmeticSlots
        return valid && tuning.save(args[1], args[2], args.takeLast(FIT_VALUES))
    }

    /** Stops the modules; the snapshot stays for whoever reads it while the plugin goes down. */
    public fun onDisable() {
        // A running calculation may finish, but the scheduler must discard its result.
        population.disable()
        jobs.cancel()
        binder.companionLifecycle?.close()
        // The last simulation turn still needs the managed IDs to protect companion bonds.
        binder.releaseAll()
        binder.companionLifecycle = null
        val (external, builtins) = modules.all().partition { it.origin != null }
        external.asReversed().forEach { it.onDisable() }
        HandlerList.unregisterAll(access)
        access.replace(null)
        if (clockLoaded) clockFile.save(gameClock.tick)
        debugTags.removeAll()
        nameplates.removeAll()
        builtins.forEach { it.onDisable() }
        // Every queued write is finished before the pool closes.
        pedigreeValue = null
        ownerIndexValue = null
        storedValue = null
        databaseValue?.close()
        databaseValue = null
    }

    // `db` of config.yml is read once at enable; a change of the database needs a restart of the server.
    private fun openDatabase(settings: DatabaseSettings) {
        databaseValue?.close()
        databaseValue = null
        pedigreeValue = null
        ownerIndexValue = null
        storedValue = null
        val database = Database.open(settings, contentRoot, gameClock.tick, log) ?: return
        database.writer.timings = timings
        database.onAnimalRecord = binder::recorded
        databaseValue = database
        pedigreeValue = SqlPedigree(database)
        ownerIndexValue = SqlOwnerIndex(database, log)
        storedValue = SqlStoredAnimals(database)
    }

    // The owner and the trust of the animal on [entity], read on its thread.
    @Suppress("ReturnCount")
    private fun bondOf(entity: Entity): Bond? {
        val taming = taming() ?: return null
        val animal = binder.get(entity) ?: return null
        val owner = taming.owner(animal) ?: return null
        val pets = companionService
        if (pets?.managed(animal.id) == true && !pets.identities.session(owner).allows(animal.id)) return null
        return Bond(owner, taming.trust(animal))
    }

    public override fun animals(): Animals = binder

    internal val companionService: CoreCompanions? get() = binder.companionLifecycle

    override fun companions(): dev.roxandi.manimals.api.Companions? = companionService

    override fun identities(): dev.roxandi.manimals.api.Identities? = companionService?.identities

    public override fun profiles(): dev.roxandi.manimals.api.AnimalProfiles = binder.policies

    /** Dispatch to a loaded animal even if its parent or offspring lives in a different region. */
    public fun onAnimal(
        id: java.util.UUID,
        task: () -> Unit,
    ): Unit = binder.onAnimal(id, task)

    public override fun species(): Species = speciesService

    public override fun spawner(): Spawner = spawnerService

    public override fun modules(): Modules = modules

    public override fun control(): AnimalControl = control

    public override fun texts(): Texts = texts

    public override fun card(): CardSettings = cardSettings()

    public override fun gameTick(): Long = gameClock.tick

    public override fun reproduction(): dev.roxandi.manimals.api.Reproduction? =
        modules.get(NamespacedId.of("reproduction")) as? dev.roxandi.manimals.api.Reproduction

    public override fun taming(): dev.roxandi.manimals.api.Taming? =
        modules.get(NamespacedId.of("taming")) as? dev.roxandi.manimals.api.Taming

    /** Dirt of the closest home station, as a share; call on the owning region. */
    public fun stallDirt(location: org.bukkit.Location): Double =
        stations
            .nearest(
                location,
                stations.searchRadius,
                use = dev.roxandi.manimals.api.StationUse.HOME,
            )?.let(stations::dirt)
            ?: 0.0

    public override fun genetics(): Genetics? = registries.genetics.all().lastOrNull()

    public override fun pedigree(): Pedigree? = pedigreeValue

    public override fun lifeJournal(): dev.roxandi.manimals.api.LifeJournal? =
        modules.get(NamespacedId.of("rp-documents")) as? dev.roxandi.manimals.api.LifeJournal

    public override fun ownerIndex(): dev.roxandi.manimals.api.OwnerIndex? = ownerIndexValue

    public override fun storedAnimals(): dev.roxandi.manimals.api.StoredAnimals? = storedValue

    public override fun storage(): dev.roxandi.manimals.api.Storage? =
        modules.get(NamespacedId.of("storage")) as? dev.roxandi.manimals.api.Storage

    public override fun pet(): dev.roxandi.manimals.api.Pet? =
        modules.get(NamespacedId.of("pet")) as? dev.roxandi.manimals.api.Pet

    public override fun protection(): ProtectionProvider? = protectionProvider()

    public override fun riding(): dev.roxandi.manimals.api.Riding? =
        modules.get(NamespacedId.of("riding")) as? dev.roxandi.manimals.api.Riding

    public override fun skins(): dev.roxandi.manimals.api.Skins? =
        modules.get(NamespacedId.of("skins")) as? dev.roxandi.manimals.api.Skins

    public override fun cosmetics(): dev.roxandi.manimals.api.Cosmetics? =
        modules.get(NamespacedId.of("cosmetics")) as? dev.roxandi.manimals.api.Cosmetics

    public override fun cosmeticCatalog(): Map<String, dev.roxandi.manimals.api.Cosmetic> =
        snapshot()?.cosmetics.orEmpty()

    public override fun models(): ModelBackend? = models

    public override fun ownership(): dev.roxandi.manimals.api.Ownership? =
        modules.get(NamespacedId.of("ownership")) as? dev.roxandi.manimals.api.Ownership

    /** The behavior of [entity], or null when it has none; `/ma behavior` uses it. */
    internal fun brainOf(entity: Entity): Brain? = behaviors.brain(entity)

    internal fun diagnosticAnimal(id: UUID): Individual? = binder.diagnosticId(id)?.let(binder::loaded)

    internal fun diagnosticBrain(id: UUID): Brain? = binder.activeBody(id)?.let(::brainOf)

    internal fun trackedAnimals(): Int = binder.tracked()

    internal fun trackedBehaviors(): Int = behaviors.running()

    /** The levels of the animals and what the last server tick spent; `/ma debug lod` shows it. */
    internal fun lodStatus(): LodStatus =
        LodStatus(
            counts = binder.lodCounts(),
            served = binder.lastServed,
            millis = binder.lastMillis(),
            budget = snapshot()?.simulation?.budget ?: SimulationSettings().budget,
        )

    internal fun compiledBehavior(id: NamespacedId): CompiledBehavior? = snapshot()?.behaviors?.get(id)

    internal fun spawnAnimal(
        species: NamespacedId,
        location: Location,
        breed: String?,
        genes: Map<String, Double>,
        profile: String,
    ) = spawnerService
        .spawnBody(species, location, breed, genes, profile, cause = dev.roxandi.manimals.api.SpawnCause.COMMAND)
        .also { spawned ->
            if (spawned != null) {
                val where = "${location.world?.name} ${location.x} ${location.y} ${location.z}"
                log("MAnimals: spawned ${spawned.animal.species} ${spawned.body.uniqueId} at $where")
            }
        }

    internal fun toggleDebugTag(entity: Entity): Boolean = debugTags.toggle(entity)

    /** The live data of [entity], for `/ma inspect` and the debug tag. */
    internal fun inspectView(entity: Entity): InspectView? {
        val data = binder.get(entity) ?: return null
        val spec = speciesService.get(data.species)
        val brain = behaviors.brain(entity)
        val behavior = brain?.snapshot() ?: data.behavior
        val mood = snapshot()?.behavior?.mood ?: MoodSettings()
        val emotions = Emotions(mood).decayed(EmotionState(data.emotions, data.emotionsAt), gameClock.tick)
        return InspectView(
            id = data.id,
            species = data.species,
            speciesName = spec?.name,
            breed = data.breed,
            seed = data.seed,
            loadedTicks = data.loadedTicks,
            seenAt = data.seenAt,
            genes = data.genes,
            personality = data.personality,
            emotions = emotions.strengths,
            emotionsAt = emotions.at,
            behavior = behavior,
            choose = brain?.chooseScores().orEmpty(),
            needs = data.needs,
            weight = data.weight,
            stage = data.stage,
            stageTicks = data.stageTicks,
            traits = data.traits,
        )
    }

    // Null while there is no model plugin or no such model: then the animations of a behavior are not checked. Every
    // stage and every breed may bring a model of its own (Q-250), so all of them count as known.
    private fun modelAnimations(species: CompiledSpecies): Set<String>? {
        val names =
            species.stages.mapNotNull { it.model }.toSet() +
                species.breeds.values.flatMap { breed -> breed.stages.values.mapNotNull { it.model } }
        val animations =
            names.flatMap { name -> modelId(name)?.let { models?.listAnimations(it)?.keys.orEmpty() }.orEmpty() }
        return animations.toSet().takeIf { it.isNotEmpty() }
    }

    private companion object {
        private const val TUNE_ARGS = 7
        private const val FIT_VALUES = 4

        // The middle of a character axis that was not rolled.
        private const val MOOD_MIDDLE = 0.5

        // The need whose bar the nameplate shows and its full satisfaction.
        private const val HUNGER = "hunger"
        private const val FULL_SATISFACTION = 100.0

        // The segments of the hunger bar.
        private const val BAR_SEGMENTS = 10

        // How often the debug tags above the animals are refreshed, in ticks.
        private const val DEBUG_PERIOD = 20L

        // A crash loses at most a minute of game time.
        private const val CLOCK_SAVE_PERIOD = 1_200L
    }
}

private fun LoadReport.summary(
    action: String,
    revision: Long,
): String {
    if (failed) return "MAnimals: $action failed; content revision $revision stays"
    val warnings = diagnostics.count { it.severity == Severity.WARNING }
    val files = snapshot?.files?.size ?: 0
    return "MAnimals: $action ok; content revision $revision, $files files, $warnings warnings"
}
