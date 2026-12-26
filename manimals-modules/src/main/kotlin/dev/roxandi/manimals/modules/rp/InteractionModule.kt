package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.AnimalMemory
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.modules.rp.domain.bonus
import dev.roxandi.manimals.modules.settings
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector

private val gestures =
    mapOf(
        Material.FEATHER to "pet",
        Material.BRUSH to "brush",
        Material.SUGAR to "treat",
        Material.BOOK to "inspect",
        Material.IRON_NUGGET to "shoe",
        Material.BUNDLE to "carry",
        Material.LEAD to "leash",
        Material.CHEST_MINECART to "harness",
        Material.STICK to "train",
    )

/** Deliberate sneak-click gestures; ordinary clicks remain available to feeding and riding. */
@Suppress("TooManyFunctions")
public class InteractionModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val nearbyEntities: (Location, Double) -> Collection<Entity>,
    private val enabled: (String) -> Boolean = { true },
    private val memory: () -> AnimalMemory? = { services.modules().get(MemoryData.id) as? AnimalMemory },
) : AnimalModule,
    Listener {
    override val id = NamespacedId.of("rp-interactions")
    override val requires = setOf(MemoryData.id)
    private val workers = Workers(services, nearbyEntities)

    @Volatile internal var settings = RpRules()

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(Bags)
    }

    override fun onSimulate(turn: SimulationTurn) {
        if (enabled("workers") && turn.animal.profile.allows("workers")) workers.work(turn, settings)
    }

    @EventHandler
    public fun unloadBags(event: AnimalDeathEvent) = Bags.drop(services.control(), event)

    override fun onEnable(snapshot: ContentSnapshot) {
        onReload(snapshot)
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onReload(snapshot: ContentSnapshot) {
        settings = RpRules(snapshot.settings(plugin.dataFolder.toPath()), plugin.logger::warning)
    }

    override fun onDisable() = HandlerList.unregisterAll(this as Listener)

    @EventHandler(ignoreCancelled = true)
    @Suppress("ReturnCount")
    public fun clicked(event: PlayerInteractAtEntityEvent) {
        if (event.hand != EquipmentSlot.HAND || !event.player.isSneaking) return
        val animal = services.animals().get(event.rightClicked) ?: return
        if (!animal.profile.allows("rp-interactions")) return
        val zone =
            hit(
                animal,
                event.rightClicked.location
                    .toVector()
                    .add(event.clickedPosition),
            ) ?: return
        if (act(animal, event.player, event.player.inventory.itemInMainHand, zone)) event.isCancelled = true
    }

    @Suppress("ReturnCount")
    private fun hit(
        animal: Animal,
        point: Vector,
    ): String? {
        val control = services.control()
        val backend = services.models() ?: return null
        val model = control.modelOf(animal) ?: return null
        val tracker = control.tracker(animal) ?: return null
        return backend
            .listBones(model)
            .filter { it.startsWith("hit#") }
            .mapNotNull { bone ->
                val pos = backend.boneWorldTransform(tracker, bone)?.offset ?: return@mapNotNull null
                bone.substringAfter('#') to point.distanceSquared(Vector(pos.x, pos.y, pos.z))
            }.minByOrNull { it.second }
            ?.takeIf { it.second <= settings.reach * settings.reach }
            ?.first
    }

    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        val bags = enabled("bags") && animal.profile.allows("bags")
        if (item.type != Material.CHEST || !bags || !workers.pack(animal)) {
            return player.isSneaking && act(animal, player, item, "body")
        }
        openBags(animal, player)
        return true
    }

    @Suppress("ReturnCount")
    private fun openBags(
        animal: Animal,
        player: Player,
    ) {
        if (services.taming()?.owner(animal) == null) return
        if (services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) != true) return
        if (player.isSneaking) {
            Bags.swap(services.control(), animal, player.inventory)
        } else {
            val contents = Bags.read(services.control(), animal) ?: return
            val items =
                contents.toSortedMap().entries.joinToString { (slot, stack) ->
                    "${slot + 1}: ${stack.type.key.key} × ${stack.amount}"
                }
            tell(player, "rp.bags", mapOf("items" to items.ifEmpty { "—" }))
        }
    }

    @Suppress("ReturnCount")
    private fun act(
        animal: Animal,
        player: Player,
        item: ItemStack,
        zone: String,
    ): Boolean {
        val action = gestures[item.type] ?: return false
        val body = services.control().body(animal) ?: return false
        if (services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) != true) return true
        val records = memory() ?: return false
        val values = mapOf("player" to player.name, "zone" to zone)
        if (action == "inspect") {
            if ((records as? InspectionCooldown)?.inspect(animal, player.uniqueId) != true) return true
            val info =
                mapOf(
                    "attitude" to records.attitude(animal, player.uniqueId).toString(),
                    "scars" to records.scars(animal).joinToString().ifEmpty { "—" },
                )
            tell(player, "rp.info", info)
        } else {
            if (!records.care(animal, player.uniqueId) { perform(action, animal, player, body, item) }) return true
            val rates =
                if (enabled("professions") &&
                    animal.profile.allows("professions")
                ) {
                    settings.rates
                } else {
                    emptyMap()
                }
            val gain = settings.trust * bonus(action, rates, player::hasPermission)
            services.taming()?.addTrust(animal, gain, "rp:$action")
        }
        services.control().emit(animal, "rp", values + ("action" to action))
        if (action == "pet") services.control().emit(animal, "petted")
        if (action == "brush") services.control().emit(animal, "brushed")
        announce(body, "rp.$action", values)
        return true
    }

    private fun perform(
        action: String,
        animal: Animal,
        player: Player,
        body: Mob,
        item: ItemStack,
    ): Boolean =
        when (action) {
            "carry" -> {
                body.width <= settings.carrySize && body.height <= settings.carrySize &&
                    body.vehicle == null && body.passengers.isEmpty() && player.addPassenger(body)
            }

            "leash" -> {
                leash(animal, body, player, item)
            }

            "treat" -> {
                item.subtract()
                true
            }

            else -> {
                true
            }
        }

    private fun leash(
        animal: Animal,
        body: Mob,
        player: Player,
        item: ItemStack,
    ): Boolean {
        if (body.isLeashed) return false
        val holder =
            if (enabled("workers") && services.control().allows(animal, "workers") &&
                player.inventory.itemInOffHand.type == Material.STRING
            ) {
                workers.hitch(body, player, settings.radiusOfWork)
            } else {
                player
            }
        return holder != null && body.setLeashHolder(holder).also { if (it) item.subtract() }
    }

    private fun announce(
        body: Mob,
        key: String,
        values: Map<String, String>,
    ) {
        val radius = settings.radius
        if (radius <= 0) return
        val here = body.location
        nearbyEntities(here, radius)
            .filterIsInstance<Player>()
            .filter { plugin.server.isOwnedByCurrentRegion(it) && it.location.distanceSquared(here) <= radius * radius }
            .forEach { tell(it, key, values) }
    }

    private fun tell(
        player: Player,
        key: String,
        values: Map<String, String>,
    ) {
        player.sendMessage(MiniMessage.miniMessage().deserialize(services.texts().line(key, player, values)))
    }
}
