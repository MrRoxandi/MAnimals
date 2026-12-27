package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.PopulationReason
import dev.roxandi.manimals.api.PopulationView
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.CoreIdentities
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.content.commandNames
import dev.roxandi.manimals.core.content.contentId
import dev.roxandi.manimals.core.content.summary
import dev.roxandi.manimals.core.db.SqlOwnerIndex
import dev.roxandi.manimals.engine.config.closest
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.UUID

internal val DIAGNOSTICS = listOf("doctor", "profile", "population", "explain")

internal class MaDiagnostics(
    private val core: MAnimalsCore,
) {
    private val replies = MaReplies { core.localization }

    fun suggest(args: List<String>): List<String>? {
        val keys =
            when (args.dropLast(1)) {
                listOf("validate", "--profile") -> core.snapshot()?.profiles?.keys
                listOf("population", "inspect"), listOf("population", "preview") -> core.snapshot()?.populations?.keys
                else -> return null
            }
        return keys.orEmpty().filter { it.startsWith(args.last()) }.sorted()
    }

    fun validation(
        report: LoadReport,
        sender: CommandSender,
        profiles: Boolean,
        name: String?,
    ): List<String> {
        val providers = providers(sender)
        if (!profiles) return providers
        val matrix = report.profileMatrix
        val details = if (name == null) matrix.toSortedMap().values.flatten() else matrix[name]
        val hint = name?.let { closest(it, matrix.keys) }?.let { "; did you mean $it?" }.orEmpty()
        return providers + (details ?: listOf("unknown profile $name$hint"))
    }

    fun run(
        sub: String,
        args: List<String>,
        sender: CommandSender,
    ): List<String> {
        val lines =
            when {
                sub == "doctor" && args.isEmpty() -> doctor(sender)
                sub == "population" -> population(args, sender)
                sub == "profile" && args.size == 2 && args.first() == "inspect" -> animal(args.last(), sender, false)
                sub == "explain" && args.size == 1 -> animal(args.single(), sender, true)
                else -> return replies.usage(sender)
            }
        return lines.map(MiniMessage.miniMessage()::escapeTags)
    }

    private fun providers(sender: CommandSender): List<String> =
        with(core.registries) {
            val backend = if (core.models() == null) "BACKEND_UNAVAILABLE" else "available"
            val pack = core.modelReadiness()
            val viewer = (sender as? Player)?.let { pack.pack(it.uniqueId).name } ?: "console"
            val identities =
                when ((core.identities() as? CoreIdentities)?.hasProvider) {
                    true -> "registered"
                    false -> "account"
                    null -> "unavailable"
                }
            listOf(
                "registered modules: ${core.modules.all().joinToString { it.id.value }}",
                "providers: items=${itemProviders.all().map { it.namespace }} " +
                    "loot=${lootProviders.all().map { it.id }}",
                "providers: crops=${cropProviders.all().map { it.id }} " +
                    "protection=${protectionProviders.all().map { it.id }}",
                "providers: seasons=${seasonProviders.all().map { it.id }} " +
                    "placeholders=${placeholderProviders.all().map { it.id }} identities=$identities",
                "live model backend=$backend pack_id=${pack.packId ?: "PACK_UNCONFIGURED"} viewer=$viewer",
            )
        }

    private fun doctor(sender: CommandSender): List<String> {
        val live = core.snapshot()
        return buildList {
            add("MAnimals revision=${core.revision} profiles=${live?.profiles?.keys}")
            add("populations=${live?.populations?.keys}")
            addAll(providers(sender))
            add(index())
            if (core.models() == null) add(reason(sender, PopulationReason.BACKEND_UNAVAILABLE))
            val pack = core.modelReadiness()
            if (pack.packId == null) {
                add(replies.line("command.population.pack", sender))
            } else if (sender is Player && pack.pack(sender.uniqueId) != ModelStatus.READY) {
                add(reason(sender, PopulationReason.VIEWER_UNCONFIRMED))
            }
            add(replies.line("command.validationHint", sender))
        }
    }

    private fun index(id: UUID? = null): String {
        val evidence = (core.ownerIndex() as? SqlOwnerIndex)?.evidence(id) ?: "UNAVAILABLE"
        val hint = if (evidence.startsWith("AVAILABLE")) "" else "; check logs and owner-index-pending/ before restart"
        return "owners_index: $evidence$hint"
    }

    private fun animal(
        text: String,
        sender: CommandSender,
        explain: Boolean,
    ): List<String> {
        val id = runCatching { UUID.fromString(text) }.getOrNull()?.takeIf { it.toString().equals(text, true) }
        val data =
            id?.let(core::diagnosticAnimal)
                ?: return replies.noTarget(sender) + if (explain && id != null) listOf(index(id)) else emptyList()
        val profile = data.profile
        val files = core.snapshot()?.files.orEmpty()
        return buildList {
            add("animal ${data.id} ${data.species} revision=${core.revision}")
            add("profile ${profile.summary()} source=${files["profiles/${profile.id}"]?.pos ?: "startup switches"}")
            add("capabilities: ${profile.capabilities.sorted().joinToString()}")
            add("command-trust=${profile.commandTrust} whistle-trust=${profile.whistleTrust} (null = default)")
            if (!explain) return@buildList
            val source = files["species/${data.species.contentId}"]
            val brain = core.diagnosticBrain(data.id)
            val state = brain?.snapshot()?.regions?.mapValues { it.value.lastOrNull()?.path }
            add("species=${source?.pos} behavior=${source?.get("behavior")?.pos} active=$state")
            val handlers = profile.commandNames().filter { brain?.handlesCommand(it) == true }
            add("pet=${profile.allows("pet")} live handlers=$handlers (before access and trust checks)")
            add("live owner=${core.taming()?.owner(data)} trust=${core.taming()?.trust(data)}")
            add(index(data.id))
            add(model(sender, core.access.diagnose(data, (sender as? Player)?.uniqueId)))
        }
    }

    @Suppress("ReturnCount")
    private fun population(
        args: List<String>,
        sender: CommandSender,
    ): List<String> {
        if (core.scheduler.independentRegions || !Bukkit.isPrimaryThread()) {
            return listOf(reason(sender, PopulationReason.UNAVAILABLE))
        }
        val service = core.populations()
        if (args == listOf("list")) {
            return service.list().map { it.counts() }.ifEmpty {
                listOf(replies.line("command.population.empty", sender))
            }
        }
        if (args.size != 2 || args.first() !in listOf("inspect", "preview")) return replies.usage(sender)
        val area = args.last()
        val view = service.inspect(area) ?: return listOf(reason(sender, PopulationReason.UNKNOWN_AREA))
        val preview = args.first() == "preview"
        val result = if (preview) service.preview(area) else view.reason
        val habitat = core.snapshot()?.populations?.get(area)
        return buildList {
            add(view.counts())
            add("world=${view.worldOccupied}/${view.worldMaximum} models=${view.worldModels}/${view.worldModelMaximum}")
            add("observers=${view.observers} evaluatedAt=${view.evaluatedAt} nextAttempt=${view.nextAttempt}")
            add("${args.first()} $area: ${reason(sender, result)}")
            if (habitat != null) {
                val breed = habitat.breeds.keys.firstOrNull()
                val status = core.access.diagnose(habitat.species.id, breed, (sender as? Player)?.uniqueId)
                add("profile=${habitat.profile.id} breed=${breed ?: "default"} ${model(sender, status)}")
            }
        }
    }

    private fun PopulationView.counts() =
        "$area $world $species active=$active dormant=$dormant reserved=$reserved target=$target max=$maximum last=$reason"

    private fun reason(
        sender: CommandSender,
        reason: PopulationReason,
    ) = "$reason: ${replies.line("command.population.$reason", sender)}"

    private fun model(
        sender: CommandSender,
        status: ModelStatus,
    ): String {
        val key =
            when (status) {
                ModelStatus.MISSING_MODEL, ModelStatus.MISSING_TEXTURES -> "MISSING_MODEL"
                ModelStatus.BACKEND_UNAVAILABLE -> "BACKEND_UNAVAILABLE"
                ModelStatus.PACK_UNCONFIGURED -> "pack"
                ModelStatus.VANILLA -> "vanilla"
                ModelStatus.READY -> "confirmed"
                ModelStatus.STALE, ModelStatus.INVALID_SPECIES_OR_BREED -> "UNAVAILABLE"
                else -> "VIEWER_UNCONFIRMED"
            }
        return "sender model=$status: ${replies.line("command.population.$key", sender)}"
    }
}
