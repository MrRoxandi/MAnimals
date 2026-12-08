package dev.roxandi.manimals.core

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.core.content.ContentCompiler
import dev.roxandi.manimals.core.content.ContentLoader
import dev.roxandi.manimals.core.content.CoreSnapshot
import dev.roxandi.manimals.core.content.DirectoryContentSource
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.module.ModuleRegistry
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.scheduler.PaperScheduler
import dev.roxandi.manimals.core.time.ServerGameClock
import dev.roxandi.manimals.engine.config.SchemaRegistry
import dev.roxandi.manimals.engine.config.Severity
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * The runtime of the plugin: it registers the modules, freezes their registries, loads the content into an atomic
 * snapshot, and gives the modules their ticks. The plugin entry point only forwards the lifecycle here.
 */
public class MAnimalsCore(
    private val plugin: Plugin,
    private val contentRoot: Path = plugin.dataFolder.toPath(),
    compilers: List<ContentCompiler> = emptyList(),
    private val log: (String) -> Unit = { message -> plugin.logger.info(message) },
) : MAnimals {
    /** The game time of the animals; the tick loop moves it. */
    public val clock: GameClock = ServerGameClock()

    /** The only way the runtime reaches the world's threads. */
    public val scheduler: AnimalScheduler = PaperScheduler(plugin)

    /** The registries the modules fill in [onLoad]. */
    public val registries: CoreRegistries = CoreRegistries(log)

    /** The modules and their load order. */
    public val modules: ModuleRegistry = ModuleRegistry(log)

    private val schemas: SchemaRegistry = SchemaRegistry { name -> plugin.server.pluginManager.getPlugin(name) != null }

    /** The text of `config.yml`, or null when there is none; its constants go into templates. */
    private val configText: () -> String? = {
        val file = contentRoot.resolve("config.yml")
        if (Files.isRegularFile(file)) file.readText() else null
    }

    private val loader: ContentLoader =
        ContentLoader(
            sources = listOf(DirectoryContentSource(contentRoot)),
            schemas = schemas,
            compilers = compilers,
            config = configText,
            log = log,
        )

    private val noAnimals: Animals = NoAnimals
    private val noSpecies: Species = NoSpecies
    private val noSpawner: Spawner = NoSpawner

    /** The snapshot in use, or null before the first successful load. */
    public fun snapshot(): CoreSnapshot? = loader.snapshot()

    /** The revision of the snapshot in use, or 0 before the first successful load. */
    public val revision: Long get() = snapshot()?.revision ?: 0

    /** Registers [modules], calls their `onLoad` in dependency order and freezes the registries. */
    public fun onLoad(modules: List<AnimalModule>) {
        modules.forEach(this.modules::register)
        val ordered = this.modules.resolve()
        ordered.forEach { it.onLoad(registries) }
        this.modules.loaded(ordered)
        this.modules.freeze()
        registries.freeze()
    }

    /** Loads the content and enables the modules with the snapshot; a failed first load gives an empty one. */
    public fun onEnable() {
        val report = loader.reload()
        logSummary("load", report)
        val snapshot = report.snapshot ?: loader.snapshot() ?: CoreSnapshot.empty()
        modules.all().forEach { it.onEnable(snapshot) }
    }

    /**
     * Builds a new snapshot and tells the modules about it; on an error the old snapshot stays and the modules are
     * not reloaded.
     */
    public fun reload(): LoadReport {
        val report = loader.reload()
        logSummary("reload", report)
        report.snapshot?.let { snapshot -> modules.all().forEach { it.onReload(snapshot) } }
        return report
    }

    /** Runs the pipeline without publishing anything; used by `/ma validate`. */
    public fun validate(): LoadReport = loader.validate()

    /** Stops the modules; the snapshot stays for whoever reads it while the plugin goes down. */
    public fun onDisable() {
        modules.all().forEach { it.onDisable() }
    }

    public override fun animals(): Animals = noAnimals

    public override fun species(): Species = noSpecies

    public override fun spawner(): Spawner = noSpawner

    public override fun modules(): Modules = modules

    private fun logSummary(
        action: String,
        report: LoadReport,
    ) {
        val revision = snapshot()?.revision ?: 0
        val warnings = report.diagnostics.count { it.severity == Severity.WARNING }
        if (report.failed) {
            log("MAnimals: $action failed; content revision $revision stays")
        } else {
            val files = report.snapshot?.files?.size ?: 0
            log("MAnimals: $action ok; content revision $revision, $files files, $warnings warnings")
        }
    }

    private object NoAnimals : Animals

    private object NoSpecies : Species

    private object NoSpawner : Spawner
}
