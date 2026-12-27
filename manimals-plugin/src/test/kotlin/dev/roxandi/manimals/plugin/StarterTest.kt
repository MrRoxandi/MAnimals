package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.CharacterIdentity
import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionStatus
import dev.roxandi.manimals.api.IdentityProvider
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.ProfileAction
import org.bukkit.Material
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.permissions.Permission
import org.bukkit.permissions.PermissionDefault
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import java.util.Locale
import java.util.UUID

@Tag("MA-S01")
internal class StarterTest : CompanionFixture() {
    private val router by lazy { commands(core, server) }

    override fun startCore() {
        server.pluginManager.addPermission(Permission("manimals.starter", PermissionDefault.TRUE))
        enable { appearanceModules(it) + cardModule(plugin, it) }
    }

    private fun run(vararg args: String): String {
        val lines = router.animals(player, args.toList())
        repeat(5) { drain() }
        return (lines + generateSequence(player::nextMessage).toList()).joinToString()
    }

    @Test
    @Tag("validateContent")
    fun `starter in English`() = journey("en", "Dismissed", "Queued", "responded")

    @Test
    @Tag("validateContent")
    fun `starter in Russian`() = journey("ru", "Отозван", "очеред", "отреагировал")

    private fun journey(
        language: String,
        dismissed: String,
        queued: String,
        final: String,
    ) {
        player.setLocale(Locale.forLanguageTag(language))
        val deny = player.addAttachment(plugin, "manimals.starter", false)
        assertTrue(run("starter").isNotBlank())
        assertTrue(collection().isEmpty())
        player.removeAttachment(deny)
        run("starter")
        val id = collection().single().id
        val key = id.toString()
        assertTrue(run("pets").let { key in it && dismissed in it }, language)
        run("activate", key)
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
        run("name", key, "Miso")
        assertTrue("Miso" in run("list"))
        val active = checkNotNull(binder.loaded(id))
        val explain = router.handle(server.consoleSender, "explain $key").single { "live handlers=" in it }
        assertTrue("pet" in explain.substringAfter("handlers=") && "play" in explain, explain)
        assertTrue(core.modules().all().none { it.id.path == "rp-interactions" })
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        for (command in listOf("pet", "play", "follow", "stay", "sit")) {
            assertEquals(10.0, core.taming()?.trust(active), command)
            var messages = run("command", key, command)
            // MockBukkit's waitAsyncTasksFinished cancels the repeating simulation tick.
            for (tick in 1..150) {
                if (final in messages) break
                scheduler.performOneTick()
                messages += generateSequence(player::nextMessage).joinToString()
            }
            assertTrue(queued in messages && final in messages, messages)
        }
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        assertFalse(PlayerInteractEntityEvent(player, checkNotNull(core.control().body(active))).callEvent())
        assertEquals(1, player.inventory.itemInMainHand.amount)
        run("dismiss", key)
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        run("activate", key)
        assertEquals(id, collection().single().id)
        assertEquals("Miso", observation().entry.name)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        binder.release(body)
        assertEquals(CompanionStatus.UNLOADED, collection().single().status)
        assertEquals(CompanionOutcome.UNLOADED, pets.activate(player, id).await().outcome)
        binder.bind(body)
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
    }

    private fun click(slot: Int) {
        assertEquals(InventoryType.CHEST, player.openInventory.type)
        val event =
            InventoryClickEvent(
                player.openInventory,
                InventoryType.SlotType.CONTAINER,
                slot,
                ClickType.LEFT,
                InventoryAction.PICKUP_ALL,
            )
        event.callEvent()
        assertTrue(event.isCancelled)
    }

    private fun details() {
        run("collection")
        assertEquals(InventoryType.CHEST, player.openInventory.type)
        click(0)
        repeat(3) { drain() }
        assertEquals(
            Material.CHEST,
            player.openInventory.topInventory
                .getItem(16)
                ?.type,
        )
    }

    @Test
    fun `menu claims activates sets and clears unsafe home dismisses and restores`() {
        fun select(slot: Int) {
            click(slot)
            repeat(5) { drain() }
        }
        run("collection")
        select(31)
        val id = collection().single().id
        run("collection")
        select(0)
        select(13)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        player.teleport(body.location)
        details()
        select(11)
        assertEquals(CompanionStatus.AT_HOME, collection().single().status)
        val floor = world.getBlockAt(8, 99, 10)
        floor.type = Material.AIR
        select(12)
        floor.type = Material.STONE
        assertEquals(null, core.homes()?.destination(id, player.uniqueId))
        select(16)
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        player.teleport(org.bukkit.Location(world, 8.5, 100.0, 8.5))
        run("collection")
        select(0)
        select(13)
        assertEquals(id, binder.loaded(id)?.id)
    }

    @Test
    @Tag("validateContent")
    fun `old handler overrides stay installed and a missing order is diagnosed`() {
        val file = plugin.dataFolder.resolve("behaviors/house_cat.yml")
        file.parentFile.mkdirs()
        val original = checkNotNull(javaClass.getResource("/content/behaviors/house_cat.yml")).readText()
        val handler = Regex(""" *- on: command\{name=pet} -> \^purr\R +priority: 80\R""")
        val old = "config-version: 1\n" + original.replace(handler, "")
        file.writeText(old)
        assertFalse(core.reload().failed)
        val report = router.handle(server.consoleSender, "validate --profile companion")
        val cat = report.single { "manimals:cat (" in it && "command handlers=" in it }
        assertTrue("pet" in cat.substringAfter("unhandled=") && "play" in cat.substringBefore("unhandled="), cat)
        val id = grant("old").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val commands = checkNotNull(core.pet()).available(checkNotNull(binder.loaded(id)), player.uniqueId)
        assertTrue("follow" in commands && "pet" !in commands)
        assertTrue("handler" in run("command", id.toString(), "pet"))
        assertEquals(old, file.readText())
    }

    @Test
    fun `region veto applies to UUID orders and the pet service`() {
        val id = grant("restricted").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val pet = checkNotNull(core.pet())
        assertTrue("play" in pet.available(animal, player.uniqueId))
        core.profiles().restrict { _, action, _ -> action != ProfileAction.CHANGE }.use {
            for (order in listOf("play", "follow", "sit", "stay", "pet")) {
                val reply = run("command", id.toString(), order)
                assertFalse("Queued" in reply, reply)
            }
            assertFalse(pet.command(animal, player.uniqueId, "play"))
            assertTrue(pet.available(animal, player.uniqueId).isEmpty())
        }
        assertTrue("Queued" in run("command", id.toString(), "play"))
    }

    @Test
    fun `a loaded coat expires without profile simulation`() = loadedTrial(false)

    @Test
    fun `a loaded coat expires while owner simulation is paused`() = loadedTrial(true)

    private fun loadedTrial(pause: Boolean) {
        val file = plugin.dataFolder.resolve("profiles/companion.yml")
        file.parentFile.mkdirs()
        val original = checkNotNull(javaClass.getResource("/content/profiles/companion.yml")).readText()
        val profile = original.replace("simulation: true", "simulation: $pause")
        file.writeText(profile.replace("departure: dismiss", "departure: stay"))
        assertFalse(core.reload().failed)
        val id = grant("loaded").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        assertEquals(pause, animal.profile.allows("simulation"))
        val skins = checkNotNull(core.skins())
        val deadline = core.gameTick() + 3
        assertTrue(skins.grantUntil(animal, "black", deadline))
        assertEquals(null, skins.set(animal, player, "black"))
        assertEquals("black", binder.loaded(id)?.skin)
        if (pause) assertTrue(player.disconnect())
        checkNotNull(MockBukkit.getMock()).scheduler.performTicks(250)
        assertTrue(core.gameTick() >= deadline)
        assertEquals(null, checkNotNull(binder.loaded(id)).skin)
    }

    @Test
    fun `a fresh starter offers only its original coat in the collection`() {
        run("starter")
        run("activate", collection().single().id.toString())
        details()
        click(14)
        repeat(3) { drain() }
        click(32)
        repeat(2) { drain() }
        val view = player.openInventory.topInventory
        assertEquals(Material.LEATHER, view.getItem(0)?.type)
        assertEquals(null, view.getItem(1))
    }

    @Test
    fun `menu sends one pet order and expires a timed coat while dismissed`() {
        val id = grant("trial").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val live = checkNotNull(binder.loaded(id))
        val skins = checkNotNull(core.skins())
        val deadline = core.gameTick() + 100
        assertTrue(skins.grantUntil(live, "black", deadline))
        assertEquals(null, skins.set(live, player, "black"))
        details()
        val commands = checkNotNull(core.pet()).available(live, player.uniqueId)
        val index = commands.indexOf("pet")
        assertTrue(index >= 0)
        click(18 + index)
        click(18 + index)
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        scheduler.performTicks(50)
        val replies = generateSequence(player::nextMessage).toList()
        assertEquals(1, replies.count { "Queued" in it }, replies.toString())
        assertEquals(1, replies.count { "responded" in it }, replies.toString())
        assertEquals("black", binder.loaded(id)?.skin)
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertTrue(core.gameTick() < deadline)
        scheduler.performTicks(100)
        assertTrue(core.gameTick() >= deadline)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val restored = checkNotNull(binder.loaded(id))
        assertEquals(null, restored.skin)
        assertFalse("black" in skins.available(restored, player))
    }

    @Test
    fun `direct card rechecks region and permission before changing the coat`() {
        val id = grant("appearance").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val body = checkNotNull(core.control().body(animal))
        assertTrue(checkNotNull(core.skins()).grant(animal, "black"))
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
        player.isSneaking = true
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        PlayerInteractEntityEvent(player, body).callEvent()
        player.isSneaking = false
        repeat(3) { drain() }
        click(32)
        repeat(2) { drain() }
        val view = player.openInventory.topInventory
        assertEquals(Material.LEATHER, view.getItem(1)?.type)
        click(1)
        core.profiles().restrict { _, action, _ -> action != ProfileAction.CHANGE }.use {
            repeat(2) { drain() }
        }
        assertEquals(null, binder.loaded(id)?.skin)
        click(1)
        val deny = player.addAttachment(plugin, "manimals.animals", false)
        repeat(2) { drain() }
        assertEquals(null, binder.loaded(id)?.skin)
        click(1)
        player.removeAttachment(deny)
        repeat(2) { drain() }
        assertEquals(null, binder.loaded(id)?.skin)
        click(1)
        repeat(2) { drain() }
        assertEquals("black", binder.loaded(id)?.skin)
    }

    @Test
    fun `only the current owner can use a native lead without RP`() {
        val id = grant("lead").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        player.inventory.setItemInMainHand(ItemStack(Material.LEAD))
        other.inventory.setItemInMainHand(ItemStack(Material.LEAD))
        assertFalse(PlayerInteractEntityEvent(other, body).callEvent())
        assertTrue(PlayerInteractEntityEvent(player, body).callEvent())
        core.profiles().restrict { _, action, _ -> action != ProfileAction.CHANGE }.use {
            assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        }
        player.inventory.setItemInMainHand(ItemStack(Material.NAME_TAG))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
    }

    @Test
    @Tag("MA-S09")
    fun `open collection cannot dismiss after reselection permission loss observation change or transfer`() {
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        var current = CharacterIdentity(first, UUID.randomUUID())
        val recipient = CharacterIdentity(UUID.randomUUID(), UUID.randomUUID())
        checkNotNull(core.identities()).register(IdentityProvider { if (it == player.uniqueId) current else recipient })
        val id = grant("menu").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)

        fun stale(change: () -> Unit) {
            details()
            click(16)
            change()
            repeat(5) { drain() }
            assertFalse(pets.changing(id))
            assertTrue(binder.loaded(id) != null)
        }
        stale {
            current = CharacterIdentity(second, UUID.randomUUID())
            current = CharacterIdentity(first, UUID.randomUUID())
        }
        val access = player.addAttachment(plugin)
        stale { access.setPermission("manimals.animals", false) }
        access.setPermission("manimals.animals", true)
        stale { (core.ownership() as OwnershipLifecycle).bound(checkNotNull(binder.loaded(id))) }
        details()
        checkNotNull(core.profiles()).restrict { _, action, _ -> action != ProfileAction.CHANGE }.use {
            click(16)
            repeat(5) { drain() }
            assertEquals(CompanionStatus.ACTIVE, collection().single().status)
        }
        details()
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        click(16)
        repeat(5) { drain() }
        assertEquals(other.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(id))))
    }
}
