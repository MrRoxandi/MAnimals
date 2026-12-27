package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBirthEvent
import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.AnimalTheftEvent
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.ProtectionFlags
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin

/** Bearer documents are redeemed against the animal, never against a copy of the item's lore. */
@Suppress("TooManyFunctions", "ReturnCount")
public class DocumentsModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val onAnimal: (java.util.UUID, () -> Unit) -> Unit,
    private val onEntity: (Entity, () -> Unit) -> Unit,
) : AnimalModule,
    Listener,
    dev.roxandi.manimals.api.LifeJournal {
    override val id = PassportData.id

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(PassportData)
    }

    override fun onEnable(snapshot: ContentSnapshot) = plugin.server.pluginManager.registerEvents(this, plugin)

    override fun onDisable() = HandlerList.unregisterAll(this as Listener)

    private fun read(animal: Animal): Passport? =
        try {
            services.control().readData(animal, PassportData) ?: Passport()
        } catch (_: IllegalArgumentException) {
            null
        }

    override fun record(
        animal: Animal,
        detail: String,
    ) {
        if (!services.control().allows(animal, "rp-documents")) return
        val data = read(animal) ?: return
        val taming = services.taming()
        val owner = if (taming == null) data.brand else taming.owner(animal)
        val entries = (data.entries + "${services.gameTick()}: $detail").takeLast(HISTORY)
        val serial = data.serial.takeIf { owner == data.brand }
        services.control().writeData(animal, PassportData, Passport(owner, serial, entries))
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public fun transferred(event: AnimalOwnershipTransfer) {
        if (!services.control().allows(event.animal, "rp-documents")) return
        val note = "owner ${event.previous} -> ${event.owner}"
        record(event.animal, note)
        services.pedigree()?.note(event.animal.id, services.gameTick(), JournalKind.NOTE, note)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public fun bond(event: AnimalBondChangeEvent) {
        if (event.reason in setOf(BondReasons.TAMED, BondReasons.RELEASED, BondReasons.FLED)) {
            record(event.animal, "${event.reason} ${services.taming()?.owner(event.animal) ?: ""}")
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public fun born(event: AnimalBirthEvent) {
        record(event.newborn, "birth")
        val detail = "offspring ${event.newborn.id}"
        listOfNotNull(event.parents.sire, event.parents.dam).distinct().forEach { id ->
            onAnimal(id) { services.animals().loaded(id)?.let { record(it, detail) } }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun hurt(event: EntityDamageEvent) {
        if (event.finalDamage > 0) services.animals().get(event.entity)?.let { record(it, "injury ${event.cause}") }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun victory(event: EntityDeathEvent) {
        val killer = event.damageSource.causingEntity ?: return
        val detail = "victory ${event.entity.type}"
        if (killer != event.entity) onEntity(killer) { services.animals().get(killer)?.let { record(it, detail) } }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public fun clicked(event: PlayerInteractEntityEvent) {
        if (event is PlayerInteractAtEntityEvent) return
        val player = event.player
        val item = player.inventory.getItem(event.hand)
        val animal = services.animals().get(event.rightClicked) ?: return
        if (!animal.profile.allows("rp-documents")) return
        val owner = services.taming()?.owner(animal) ?: return
        if (item.type == Material.PAPER && player.isSneaking && event.hand == EquipmentSlot.HAND) {
            event.isCancelled = true
            if (present(animal, player, item)) player.inventory.setItemInMainHand(item)
        } else if (item.type == Material.LEAD && owner != player.uniqueId) {
            lead(event, animal, item)
        }
    }

    private fun lead(
        event: PlayerInteractEntityEvent,
        animal: Animal,
        item: ItemStack,
    ) {
        val player = event.player
        if (player.hasPermission("manimals.ownership.bypass") ||
            services.ownership()?.can(animal, player.uniqueId, dev.roxandi.manimals.api.AccessRights.MANAGE) == true
        ) {
            return
        }
        event.isCancelled = true
        val body = services.control().body(animal) ?: return
        if (!player.isSneaking || body.isLeashed) return
        if (theft(animal, player, body.location) && body.setLeashHolder(player)) {
            player.inventory.setItem(event.hand, item.subtract())
        }
    }

    internal fun theft(
        animal: Animal,
        player: Player,
        at: Location,
    ): Boolean =
        services.control().allows(animal, "rp-documents") &&
            services.protection()?.allowed(ProtectionFlags.THEFT, at, player) == true &&
            AnimalTheftEvent(animal, player.uniqueId).callEvent() &&
            services.control().allows(animal, "rp-documents")

    internal fun present(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        if (item.amount != 1 || !services.control().allows(animal, "rp-documents")) return false
        val actor = services.identities()?.session(player.uniqueId)
        if (actor?.allows(animal.id) == false || services.companions()?.changing(animal.id) == true) return false
        val token = item.itemMeta.persistentDataContainer.get(PassportData.seal, PersistentDataType.STRING)
        if (!redeem(animal, player, token) || actor?.allows(animal.id) == false) return false
        return issue(animal, player, item, token == null)
    }

    private fun redeem(
        animal: Animal,
        player: Player,
        token: String?,
    ): Boolean {
        val taming = services.taming() ?: return false
        val owner = taming.owner(animal) ?: return false
        val data = read(animal) ?: return false
        if (token != null && !validSeal(data, owner, animal, token)) return false
        if (player.uniqueId != owner) {
            if (token == null || services.ownership() == null) return false
            if (!taming.transfer(animal, owner, player.uniqueId)) return false
        }
        return taming.owner(animal) == player.uniqueId
    }

    private fun issue(
        animal: Animal,
        player: Player,
        item: ItemStack,
        blank: Boolean,
    ): Boolean {
        val current = read(animal) ?: return false
        val entries =
            if (blank && current.serial != null) {
                (current.entries + "${services.gameTick()}: passport reissued").takeLast(HISTORY)
            } else {
                current.entries
            }
        val issued = current.copy(brand = player.uniqueId, serial = java.util.UUID.randomUUID(), entries = entries)
        if (!services.control().writeData(animal, PassportData, issued)) return false
        val meta = item.itemMeta
        val seal = meta.persistentDataContainer
        seal.set(PassportData.seal, PersistentDataType.STRING, "${animal.id}:${issued.serial}")
        meta.displayName(Component.text("Passport · ${animal.species}"))
        meta.lore((listOf("${animal.id}", "Brand: ${issued.brand}") + issued.entries).map { Component.text(it) })
        return item.setItemMeta(meta)
    }

    private fun validSeal(
        data: Passport,
        owner: java.util.UUID,
        animal: Animal,
        token: String,
    ) = data.brand == owner && data.serial != null && token == "${animal.id}:${data.serial}"
}

private const val HISTORY = 50
