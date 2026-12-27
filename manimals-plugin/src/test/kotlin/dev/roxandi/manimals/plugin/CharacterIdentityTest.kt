package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.adapter.inventory.AnimalCard
import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.AnimalCommandCompleted
import dev.roxandi.manimals.api.AnimalInteractionEvent
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.CharacterIdentity
import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.IdentityProvider
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.command.MaCommands
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.EntityMock
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

@Tag("MA-S09")
internal class CharacterIdentityTest : CompanionFixture() {
    private val first = UUID(1, 1)
    private val second = UUID(2, 2)
    private val identities get() = checkNotNull(core.identities())
    private val actors = mutableMapOf<UUID, CharacterIdentity>()
    private val provider = IdentityProvider { actors[it] }

    @Test
    fun `doctor distinguishes an identity provider from the account fallback without looking up players`() {
        val commands = MaCommands(core, plugin.server)

        fun report() = commands.handle(plugin.server.consoleSender, "doctor").joinToString()
        assertTrue("identities=account" in report())
        var calls = 0
        val observing =
            IdentityProvider {
                calls++
                null
            }
        identities.register(observing).use { assertTrue("identities=registered" in report()) }
        assertEquals(0, calls)
        assertTrue("identities=account" in report())
    }

    private fun switch(
        character: UUID,
        account: UUID = player.uniqueId,
    ) {
        actors[account] = CharacterIdentity(character, UUID.randomUUID())
    }

    private fun visible() =
        (identities.session(player.uniqueId).companions().await() as CompanionRead.Ready).entries.map { it.id }

    @Test
    fun `missing scoped body stays unloaded when another character tries recall or summon`() {
        identities.register(provider)
        switch(first)
        val id = grant("unloaded").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        binder.release(checkNotNull(core.control().body(checkNotNull(binder.loaded(id)))))
        val unloaded = observation()
        assertEquals(OwnerStatus.UNLOADED, unloaded.status)
        val ownership = checkNotNull(core.ownership())
        switch(second)
        var result: RecallResult? = null
        ownership.recall(id, player) { result = it }
        assertEquals(unloaded, observation())
        assertEquals(RecallResult.DENIED, result)
        var summoned: Boolean? = null
        ownership.summon(id, player) { summoned = it }
        drain()
        assertEquals(false, summoned)
        assertEquals(unloaded, observation())
        switch(first)
        ownership.recall(id, player) { result = it }
        assertEquals(RecallResult.UNAVAILABLE, result)
        assertEquals(OwnerStatus.UNKNOWN, observation().status)
    }

    @Test
    fun `travel rejects a new active observation for the same body and character`() {
        plugin.dataFolder.resolve("config.yml").writeText("whistle: {on_travel: true}")
        assertFalse(core.reload().failed)
        identities.register(provider)
        switch(first)
        val id = grant("observation").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val body = checkNotNull(core.control().body(animal))
        val origin = body.location
        val from = player.location
        world.getBlockAt(12, 99, 10).type = Material.STONE
        player.teleport(Location(world, 12.5, 100.0, 8.5))
        var calls = 0
        onRecall = { calls++ }
        val revision = observation().revision
        PlayerTeleportEvent(player, from, player.location).callEvent()
        (core.ownership() as OwnershipLifecycle).bound(animal)
        assertTrue(observation().revision != revision)
        assertEquals(OwnerStatus.ACTIVE, observation().status)
        drain()
        assertEquals(0, calls)
        assertEquals(origin, body.location)
        PlayerTeleportEvent(player, from, player.location).callEvent()
        drain()
        assertEquals(1, calls)
    }

    @ParameterizedTest
    @CsvSource(
        "permission,false",
        "reconnect,false",
        "world,false",
        "character,false",
        "custody,false",
        "permission,true",
        "reconnect,true",
        "world,true",
        "character,true",
        "custody,true",
    )
    fun `a manager must retain the same authority through command application`(
        change: String,
        afterPerception: Boolean,
    ) {
        var custody = true
        identities.register(
            object : IdentityProvider {
                override fun current(account: UUID) = actors[account]

                override fun custody(
                    actor: CharacterIdentity,
                    ownerCharacter: UUID,
                    animal: UUID,
                    right: String,
                ) = custody && actor.character == second && right == AccessRights.MANAGE
            },
        )
        switch(first)
        switch(second, other.uniqueId)
        val id = grant("order").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        assertTrue(checkNotNull(core.ownership()).grant(animal, other.uniqueId, setOf(AccessRights.MANAGE)))
        val ticket = checkNotNull(core.pet()).submit(animal, other.uniqueId, "sit") as PetCommandResult.Accepted
        val outcomes = mutableListOf<PetCommandExecution>()
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun completed(event: AnimalCommandCompleted) {
                    if (ticket.commandId == event.commandId) outcomes += event.execution
                }
            },
            plugin,
        )
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        if (afterPerception) {
            var perceived = false
            core.profiles().restrict { _, action, _ ->
                if (action == ProfileAction.CHANGE) perceived = true
                true
            }
            // MockBukkit's waitAsyncTasksFinished can tick again and apply the order before revocation.
            repeat(30) { if (!perceived) scheduler.performOneTick() }
            assertTrue(perceived)
        }
        assertEquals(PetCommandExecution.PENDING, ticket.execution)
        assertTrue(outcomes.isEmpty())
        when (change) {
            "permission" -> {
                other.addAttachment(plugin, "manimals.animals", false)
            }

            "world" -> {
                other.teleport(server.addSimpleWorld("away").spawnLocation)
            }

            "character" -> {
                switch(second, other.uniqueId)
            }

            "custody" -> {
                custody = false
            }

            "reconnect" -> {
                assertTrue(other.disconnect() && other.reconnect())
                other.teleport(player.location)
            }
        }
        repeat(15) {
            scheduler.performOneTick()
            scheduler.waitAsyncTasksFinished()
        }
        assertFalse(core.control().inState(animal, "activity/sit"))
        assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
        assertEquals(listOf(PetCommandExecution.FAILED_STALE), outcomes)
    }

    @Test
    fun `queued orders and recall callbacks retain the submitting session`() {
        identities.register(provider)
        switch(first)
        val id = grant("command").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val ticket = checkNotNull(core.pet()).submit(animal, player.uniqueId, "sit") as PetCommandResult.Accepted
        switch(second)
        switch(first)
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        scheduler.performTicks(20)
        scheduler.waitAsyncTasksFinished()
        assertEquals(PetCommandExecution.FAILED_STALE, ticket.execution)
        val body = checkNotNull(core.control().body(animal))
        val origin = body.location
        world.getBlockAt(12, 99, 10).type = Material.STONE
        player.teleport(Location(world, 12.5, 100.0, 8.5))
        onRecall = {
            switch(second)
            switch(first)
        }
        val commands = MaCommands(core, server)
        generateSequence(player::nextMessage).toList()
        commands.animals(player, listOf("recall", id.toString()))
        drain()
        assertEquals(origin, body.location)
        assertNull(player.nextMessage())
        onRecall = {}
        assertEquals(CompanionOutcome.OK, pets.recall(player, id).await().outcome)
    }

    @Test
    fun `custody requires an access grant and the delegated character and cannot convey title`() {
        identities.register(
            object : IdentityProvider {
                override fun current(account: UUID) = actors[account]

                override fun custody(
                    actor: CharacterIdentity,
                    ownerCharacter: UUID,
                    animal: UUID,
                    right: String,
                ) = actor.character == second && ownerCharacter == first && right == AccessRights.MANAGE
            },
        )
        switch(first)
        switch(second, other.uniqueId)
        val id = grant("custody").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val ownership = checkNotNull(core.ownership())
        assertFalse(ownership.can(animal, other.uniqueId, AccessRights.MANAGE))
        assertTrue(ownership.grant(animal, other.uniqueId, setOf(AccessRights.MANAGE, AccessRights.FEED)))
        assertTrue(ownership.can(animal, other.uniqueId, AccessRights.MANAGE))
        assertFalse(ownership.can(animal, other.uniqueId, AccessRights.FEED))
        assertFalse(identities.session(other.uniqueId).allows(id))
        val commands = MaCommands(core, server)
        val order = listOf("command", id.toString(), "pet")
        assertTrue("Queued" in commands.animals(other, order).single())
        assertEquals(CompanionOutcome.DENIED, pets.transfer(other, id, player).await().outcome)
        switch(UUID.randomUUID(), other.uniqueId)
        assertFalse("Queued" in commands.animals(other, order).single())
        assertFalse(ownership.can(animal, other.uniqueId, AccessRights.MANAGE))
        assertEquals(player.uniqueId, core.taming()?.owner(animal))
    }

    @Test
    fun `legacy taming and promotion keep UUID title while stray adoption requires a selection`() {
        plugin.dataFolder.resolve("profiles").mkdirs()
        plugin.dataFolder.resolve("profiles/farm.yml").writeText(
            "lifecycle: persistent\ncapabilities: {behavior: true, taming: true, ownership: true}",
        )
        plugin.dataFolder.resolve("profiles/stray.yml").writeText(
            "lifecycle: ephemeral\ncapabilities: {behavior: true}\npolicies: {adoption: allow}",
        )
        assertFalse(core.reload().failed)
        identities.register(provider)

        fun bind(profile: String): Individual {
            val raw =
                Individual(
                    UUID.randomUUID(),
                    cat,
                    null,
                    2,
                    emptyMap(),
                    profile = checkNotNull(core.profiles().resolve(profile, cat)),
                )
            val source = body().apply { location = player.location }
            codec.write(source.persistentDataContainer, raw)
            server.registerEntity(source)
            binder.bind(source)
            return checkNotNull(binder.loaded(raw.id))
        }
        val stray = bind("stray")
        val legacy = bind("legacy")
        val farm = bind("farm")
        val taming = checkNotNull(core.taming())
        assertTrue(taming.tame(farm, player.uniqueId, "feeding"))
        assertTrue(taming.tame(legacy, player.uniqueId, "feeding"))
        assertTrue(checkNotNull(core.ownership()).can(legacy, player.uniqueId, AccessRights.MANAGE))
        assertEquals(CompanionOutcome.DENIED, pets.adopt(player, stray.id, "companion").await().outcome)
        switch(first)
        assertEquals(CompanionOutcome.OK, pets.adopt(player, legacy.id, "companion").await().outcome)
        switch(second)
        assertTrue(checkNotNull(core.ownership()).can(farm, player.uniqueId, AccessRights.MANAGE))
        assertFalse(pets.managed(farm.id))
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, legacy.id).await().outcome)
        assertNull(taming.owner(checkNotNull(binder.loaded(stray.id))))
        assertEquals(CompanionOutcome.OK, pets.adopt(player, stray.id, "companion").await().outcome)
        switch(first)
        assertEquals(listOf(legacy.id), visible())
        assertEquals(2, collection().size)
    }

    @Test
    fun `a scoped card rejects a legacy observation during selection and delivery`() {
        core.onDisable()
        plugin.dataFolder.resolve("config.yml").writeText("card: {gui: false, chat: true}")
        val pending = ArrayDeque<() -> Unit>()
        lateinit var card: AnimalCard
        var legacy = false
        enable { host ->
            val services =
                object : MAnimals by host {
                    override fun ownership(): Ownership? {
                        val actual = host.ownership() ?: return null
                        return if (legacy) {
                            object : Ownership by actual {
                                override fun ownedState(player: UUID) = super<Ownership>.ownedState(player)
                            }
                        } else {
                            actual
                        }
                    }
                }
            card = AnimalCard(plugin, services, { it() }, { _, show -> pending.add(show) }, { error(it) })
            listOf(card)
        }
        identities.register(provider)
        switch(first)
        val id = grant("scoped-card").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        player.isSneaking = true
        generateSequence(player::nextMessage).toList()
        card.clicked(PlayerInteractEntityEvent(player, body))
        legacy = true
        pending.removeFirst().invoke()
        assertNull(player.nextMessage())
        card.clicked(PlayerInteractEntityEvent(player, body))
        assertTrue(pending.isEmpty())
    }

    @Test
    fun `a pending card and collection reply cannot cross a switch away and back`() {
        core.onDisable()
        plugin.dataFolder.resolve("config.yml").writeText("card: {gui: false, chat: true}")
        val pending = ArrayDeque<() -> Unit>()
        lateinit var card: AnimalCard
        enable {
            card = AnimalCard(plugin, it, { task -> task() }, { _, show -> pending.add(show) }, { error(it) })
            listOf(card)
        }
        identities.register(provider)
        switch(first)
        val id = grant("menu").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val body = checkNotNull(core.control().body(animal))
        val commands = MaCommands(core, server)
        player.isSneaking = true

        fun click() = card.clicked(PlayerInteractEntityEvent(player, body))

        fun messages() = generateSequence(player::nextMessage).toList()
        click()
        pending.removeFirst().invoke()
        assertTrue(messages().isNotEmpty())
        click()
        val revision = observation().revision
        (core.ownership() as OwnershipLifecycle).bound(animal)
        assertTrue(observation().revision != revision)
        pending.removeFirst().invoke()
        assertTrue(messages().isEmpty())
        click()
        commands.animals(player, listOf("pets"))
        switch(second)
        assertEquals(commands.animals(other, emptyList()), commands.animals(player, emptyList()))
        switch(first)
        pending.removeFirst().invoke()
        repeat(4) { drain() }
        assertTrue(messages().isEmpty())
    }

    @Test
    fun `ordinary passport transfer rechecks the recipient after the tame event`() {
        core.onDisable()
        val files = plugin.dataFolder.resolve("modules").apply { mkdirs() }
        files.resolve("rp-documents.yaml").writeText("enabled: true")
        enable()
        val source = body().apply { location = player.location }
        val id = UUID.randomUUID()
        codec.write(source.persistentDataContainer, Individual(id, cat, null, 2, emptyMap()))
        server.registerEntity(source)
        binder.bind(source)
        val animal = checkNotNull(binder.loaded(id))
        val taming = checkNotNull(core.taming())
        assertTrue(taming.tame(animal, player.uniqueId, "feeding"))
        identities.register(provider)
        switch(second, other.uniqueId)
        player.isSneaking = true
        player.inventory.setItemInMainHand(ItemStack(Material.PAPER))
        PlayerInteractEntityEvent(player, source).callEvent()
        val passport = player.inventory.itemInMainHand.clone()
        assertTrue(passport.itemMeta.hasLore())
        other.isSneaking = true
        other.inventory.setItemInMainHand(passport)
        var changed = false
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalTameEvent) {
                    if (!changed && event.method == "transfer") {
                        changed = true
                        switch(first, other.uniqueId)
                        switch(second, other.uniqueId)
                    }
                }
            },
            plugin,
        )
        PlayerInteractEntityEvent(other, source).callEvent()
        assertTrue(changed)
        assertEquals(player.uniqueId, taming.owner(animal))
        PlayerInteractEntityEvent(other, source).callEvent()
        assertEquals(other.uniqueId, taming.owner(animal))
        switch(first, other.uniqueId)
        assertTrue(checkNotNull(core.ownership()).can(animal, other.uniqueId, AccessRights.MANAGE))
    }

    @Test
    fun `character proof guards passport reissue and transfer preserves history`() {
        core.onDisable()
        val folder = plugin.dataFolder
        folder.resolve("modules").mkdirs()
        folder.resolve("modules/rp-documents.yaml").writeText("enabled: true")
        folder.resolve("profiles").mkdirs()
        folder.resolve("profiles/companion.yml").writeText(
            "capabilities: {behavior: true, taming: true, ownership: true, pet: true, rp-documents: true}\n" +
                "policies: {max-active-per-owner: 1, summon: same-world-safe}",
        )
        enable()
        identities.register(provider)
        switch(first)
        switch(second, other.uniqueId)
        val id = grant("papers").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        checkNotNull(core.lifeJournal()).record(animal, "vaccinated")
        val body = checkNotNull(core.control().body(animal))

        fun present(
            actor: Player,
            item: ItemStack = ItemStack(Material.PAPER),
        ): ItemStack {
            actor.isSneaking = true
            actor.inventory.setItemInMainHand(item)
            PlayerInteractEntityEvent(actor, body).callEvent()
            return actor.inventory.itemInMainHand.clone()
        }
        val original = present(player)
        assertTrue(original.itemMeta.hasLore())
        player.addAttachment(plugin, "manimals.ownership.bypass", true)
        other.addAttachment(plugin, "manimals.ownership.bypass", true)
        switch(second)
        assertFalse(present(player).itemMeta.hasLore())
        assertEquals(original, present(other, original.clone()))
        assertEquals(player.uniqueId, core.taming()?.owner(animal))
        switch(first)
        assertTrue(
            present(player)
                .itemMeta
                .lore()
                .toString()
                .contains("reissued"),
        )
        assertEquals(original, present(player, original.clone()))
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        val history = present(other).itemMeta.lore().toString()
        assertTrue("vaccinated" in history && "owner " in history)
        assertEquals(other.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(id))))
    }

    @Test
    fun `gesture event and delayed travel cannot reuse the same character after reselection`() {
        core.onDisable()
        plugin.dataFolder.resolve("config.yml").writeText("whistle: {on_travel: true}")
        val files = plugin.dataFolder.resolve("modules").apply { mkdirs() }
        files.resolve("rp-memory.yaml").writeText("enabled: true")
        files.resolve("rp-interactions.yaml").writeText(
            """
            enabled: true
            rp:
              interactions:
                - {profile: companion, gesture: click, item: minecraft:salmon, action: feed}
            """.trimIndent(),
        )
        enable()
        identities.register(provider)
        switch(first)
        val id = grant("travel").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        var calls = 0
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalInteractionEvent) {
                    if (event.actor == player.uniqueId && ++calls == 1) {
                        switch(second)
                        switch(first)
                    }
                }
            },
            plugin,
        )
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        PlayerInteractEntityEvent(player, body).callEvent()
        assertEquals(2, player.inventory.itemInMainHand.amount)
        PlayerInteractEntityEvent(player, body).callEvent()
        assertEquals(1, player.inventory.itemInMainHand.amount)
        val from = player.location
        val start = body.location
        world.getBlockAt(12, 99, 10).type = Material.STONE
        player.teleport(Location(world, 12.5, 100.0, 8.5))
        PlayerTeleportEvent(player, from, player.location).callEvent()
        switch(second)
        switch(first)
        drain()
        assertEquals(start, body.location)
        PlayerTeleportEvent(player, from, player.location).callEvent()
        drain()
        assertEquals(12.5, body.location.x)
    }

    @Test
    fun `existing UUID grants stay visible but scoped grants require proof after restart`() {
        val ordinary = grant("ordinary").id
        val before = identities.session(player.uniqueId)
        val oldEntry = collection().single()
        assertTrue(before.allows(oldEntry))
        assertFalse(identities.session(other.uniqueId).allows(oldEntry))
        identities.register(provider)
        assertFalse(before.current())
        assertEquals(CompanionOutcome.DENIED, grant("denied").outcome)
        switch(first)
        val scoped = grant("starter:${player.uniqueId}").id
        val session = identities.session(player.uniqueId)
        val stale = session.companions()
        switch(second)
        assertEquals(listOf(ordinary), visible())
        assertEquals(CompanionOutcome.DENIED, pets.activate(player, scoped).await().outcome)
        assertEquals(CompanionOutcome.CONFLICT, grant("starter:${player.uniqueId}").outcome)
        switch(first)
        assertFalse(session.current())
        assertFalse(session.allows(scoped))
        assertEquals(CompanionRead.Unavailable, stale.await())
        assertEquals(setOf(ordinary, scoped), visible().toSet())
        core.onDisable()
        enable()
        assertEquals(2, collection().size)
        assertEquals(listOf(ordinary), visible())
        assertEquals(CompanionOutcome.DENIED, pets.activate(player, scoped).await().outcome)
        identities.register { error("lookup unavailable") }.use {
            assertEquals(listOf(ordinary), visible())
            assertEquals(CompanionOutcome.DENIED, grant("failed").outcome)
        }
        identities.register(provider)
        val original = collection().single { it.id == scoped }
        val fresh = identities.session(player.uniqueId)
        assertTrue(fresh.allows(original))
        assertEquals(CompanionOutcome.OK, pets.activate(player, scoped).await().outcome)
        assertFalse(fresh.allows(original))
        switch(second)
        val another = grant("another").id
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, pets.activate(player, another).await().outcome)
        player.addAttachment(plugin, "manimals.limit.3", true)
        assertEquals(CompanionOutcome.COLLECTION_LIMIT, grant("fourth").outcome)
    }

    @Test
    fun `both sides of a queued transfer must retain the original session`() {
        identities.register(provider)
        switch(first)
        switch(second, other.uniqueId)
        val id = grant("shop").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val transfer = pets.transfer(player, id, other)
        switch(second)
        switch(first)
        assertEquals(CompanionOutcome.STALE, transfer.await().outcome)
        val retry = pets.transfer(player, id, other)
        switch(first, other.uniqueId)
        assertEquals(CompanionOutcome.STALE, retry.await().outcome)
        assertEquals(listOf(id), visible())
        assertEquals(player.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(id))))
        switch(second, other.uniqueId)
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        switch(first, other.uniqueId)
        assertEquals(CompanionOutcome.DENIED, pets.dismiss(other, id).await().outcome)
        switch(second, other.uniqueId)
        assertEquals(CompanionOutcome.OK, pets.dismiss(other, id).await().outcome)
        assertEquals(CompanionOutcome.REPLAYED, grant("shop").outcome)
        assertTrue(visible().isEmpty())
    }

    @Test
    fun `switches revoke home commands recall and queued dismissal without changing title`() {
        identities.register(provider)
        switch(first)
        val id = grant("home").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val body = checkNotNull(core.control().body(animal))
        val homes = checkNotNull(core.homes())
        player.teleport(body.location)
        assertTrue(homes.set(id, player))
        val home = checkNotNull(homes.destination(id, player.uniqueId))
        val owner = checkNotNull(core.ownership())
        val pending = pets.dismiss(player, id)
        switch(second)
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        assertFalse(owner.can(animal, player.uniqueId, AccessRights.MANAGE))
        assertFalse(homes.clear(id, player))
        assertNull(homes.destination(id, player.uniqueId))
        assertFalse(checkNotNull(core.pet()).command(animal, player.uniqueId, "follow"))
        assertEquals(CompanionOutcome.DENIED, pets.recall(player, id).await().outcome)
        switch(first)
        core
            .profiles()
            .restrict { _, action, _ ->
                if (action == ProfileAction.ENTER) {
                    switch(second)
                    switch(first)
                }
                true
            }.use { assertFalse(homes.clear(id, player)) }
        assertEquals(home, homes.destination(id, player.uniqueId))
        assertEquals(player.uniqueId, core.taming()?.owner(animal))
    }
}

@Tag("MA-S09")
internal class GesturePriorityTest : CompanionFixture() {
    private val gestures = plugin.dataFolder.resolve("modules/rp-interactions.yaml")

    override fun startCore() {
        val files = plugin.dataFolder.resolve("modules").apply { mkdirs() }
        files.resolve("rp-documents.yaml").writeText("enabled: true")
        files.resolve("rp-memory.yaml").writeText("enabled: true")
        gestures.writeText("enabled: true")
        plugin.dataFolder.resolve("species").mkdirs()
        plugin.dataFolder.resolve("species/horse.yml").writeText(
            """
            name: Horse
            body: {type: HORSE, movement: ground}
            behavior: {extends: [house_cat]}
            taming: [feeding]
            """.trimIndent(),
        )
        val profiles = plugin.dataFolder.resolve("profiles").apply { mkdirs() }
        profiles.resolve("stray.yml").writeText("capabilities: {behavior: true}\npolicies: {adoption: allow}")
        profiles.resolve("clinic.yml").writeText(
            "capabilities: {taming: true, ownership: true, rp-memory: true, rp-interactions: true, rp-documents: true}",
        )
        enable()
    }

    private fun bind(
        body: EntityMock,
        species: NamespacedId,
        adopt: Boolean = false,
    ): Individual {
        body.location = player.location
        val id = UUID.randomUUID()
        val profile = checkNotNull(core.profiles().resolve(if (adopt) "stray" else "clinic", species))
        codec.write(body.persistentDataContainer, Individual(id, species, null, 2, emptyMap(), profile = profile))
        server.registerEntity(body)
        binder.bind(body)
        if (adopt) {
            assertEquals(CompanionOutcome.OK, pets.adopt(player, id, "companion").await().outcome)
        } else {
            assertTrue(checkNotNull(core.taming()).tame(checkNotNull(binder.loaded(id)), player.uniqueId, "feeding"))
        }
        return checkNotNull(binder.loaded(id))
    }

    @Test
    @Tag("R-RP-05")
    fun `explicit paper inspection owns blank paper even on denial and preserves sealed transfers`() {
        val source = body()
        val animal = bind(source, cat)

        fun present(
            actor: Player,
            item: ItemStack,
        ): ItemStack {
            actor.isSneaking = true
            actor.inventory.setItemInMainHand(item.clone())
            assertFalse(PlayerInteractEntityEvent(actor, source).callEvent())
            return actor.inventory.itemInMainHand.clone()
        }
        val blank = ItemStack(Material.PAPER)
        val original = present(player, blank)
        assertTrue(original.itemMeta.hasLore())
        gestures.writeText(
            """
            enabled: true
            rp:
              interactions:
                - {profile: clinic, gesture: sneak, item: minecraft:paper, action: inspect, permission: clinic.inspect}
            """.trimIndent(),
        )
        assertFalse(core.reload().failed)
        var inspections = 0
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalInteractionEvent) {
                    if (event.definition.action == "inspect") inspections++
                }
            },
            plugin,
        )
        assertEquals(blank, present(player, blank))
        assertEquals(0, inspections)
        player.addAttachment(plugin, "clinic.inspect", true)
        assertEquals(blank, present(player, blank))
        assertEquals(1, inspections)
        present(other, original)
        assertEquals(other.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(animal.id))))
        present(player, original)
        assertEquals(other.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(animal.id))))
        assertEquals(1, inspections)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `only a current manager holding the RP horse lead can remove it`(companion: Boolean) {
        var session = UUID.randomUUID()
        checkNotNull(core.identities()).register(
            object : IdentityProvider {
                override fun current(account: UUID) = CharacterIdentity(account, session)

                override fun custody(
                    actor: CharacterIdentity,
                    ownerCharacter: UUID,
                    animal: UUID,
                    right: String,
                ) = actor.character == other.uniqueId && right == AccessRights.MANAGE
            },
        )
        val horse =
            object : HorseMock(server, UUID.randomUUID()) {
                private var tether: Entity? = null

                override fun isLeashed() = tether != null

                override fun getLeashHolder(): Entity = checkNotNull(tether)

                override fun setLeashHolder(holder: Entity?): Boolean {
                    tether = holder
                    return true
                }
            }
        val animal = bind(horse, NamespacedId.of("horse"), companion)
        val ownership = checkNotNull(core.ownership())
        assertTrue(ownership.grant(animal, other.uniqueId, setOf(AccessRights.MANAGE)))
        other.isSneaking = true
        other.inventory.setItemInMainHand(ItemStack(Material.LEAD))
        assertFalse(PlayerInteractEntityEvent(other, horse).callEvent())
        assertEquals(other, horse.leashHolder)
        other.isSneaking = false
        other.inventory.setItemInMainHand(ItemStack(Material.AIR))
        assertFalse(PlayerInteractEntityEvent(player, horse).callEvent())
        core
            .profiles()
            .restrict { _, action, _ ->
                if (action == ProfileAction.CHANGE) session = UUID.randomUUID()
                true
            }.use { assertFalse(PlayerInteractEntityEvent(other, horse).callEvent()) }
        assertTrue(PlayerInteractEntityEvent(other, horse).callEvent())
        assertTrue(ownership.revoke(animal, other.uniqueId))
        assertFalse(PlayerInteractEntityEvent(other, horse).callEvent())
    }
}
