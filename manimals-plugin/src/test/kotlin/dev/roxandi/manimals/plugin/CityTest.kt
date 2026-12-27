package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CosmeticReasons
import dev.roxandi.manimals.api.ForagePolicy
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.SpawnFailure
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.Fixtures
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Cat
import org.bukkit.entity.Entity
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("MA-S02")
@Tag("validateContent")
internal class CityTest : CompanionFixture() {
    override fun startCore() {
        val files = Fixtures.all()
        val recipes =
            listOf(
                "profiles/ambient",
                "profiles/stray",
                "profiles/farm",
                "species/cow",
                "populations/city_square",
                "populations/market",
                "cosmetics/cat_collar",
                "cosmetics/cat_coat",
                "cosmetics/cat_tag",
            )
        for (file in recipes) {
            val target = plugin.dataFolder.resolve("$file.yml")
            target.parentFile.mkdirs()
            target.writeText(files.getValue("optional/$file.yml").replace("world: city", "world: ${world.name}"))
        }
        val config = "model_readiness: { pack_id: '$pack' }\nsimulation: { budget: { max_ms: 5000 } }"
        plugin.dataFolder.resolve("config.yml").writeText(config)
        enable {
            appearanceModules(it) + reproductionModule(plugin, it) +
                healthModule(plugin, it, false) + cardModule(plugin, it)
        }
        val report = core.reload()
        assertTrue(report.diagnostics.isEmpty(), report.diagnostics.toString())
        val models = FakeModelBackend()
        core.models =
            object : ModelBackend by models {
                override fun hasModel(model: NamespacedId) =
                    model.path in setOf("pigeon_rock", "pigeon_silver", "pigeon_fantail", "pigeon_pied")

                override fun spawnTracker(
                    entity: Entity,
                    model: NamespacedId,
                ): ModelTracker? = models.spawnTracker(entity, NamespacedId.of("test_bird"))
            }
        for (x in 1..2) world.loadChunk(x, 0)
        for (x in 22..40) {
            for (z in 4..14) {
                world.getBlockAt(x, 64, z).type = Material.STONE
                for (y in 65..67) world.getBlockAt(x, y, z).type = Material.AIR
            }
        }
        other.teleport(Location(world, 9.5, 65.0, 8.5))
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        PlayerResourcePackStatusEvent(other, pack, Status.SUCCESSFULLY_LOADED).callEvent()
    }

    @Test
    fun `the same server keeps separate companion city and farm roles across rebind`() {
        val director = core.populations()
        val result = director.spawnPopulation("city_square").await()
        val bird = checkNotNull(binder.loaded(checkNotNull(result.id) { result.reason.toString() }))
        val id = grant("shop:square:42").id
        assertEquals(CompanionOutcome.REPLAYED, grant("shop:square:42").outcome)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val pet = checkNotNull(binder.loaded(id))
        val cosmetics = checkNotNull(core.cosmetics())
        for (material in listOf(Material.RED_DYE, Material.LEATHER_CHESTPLATE, Material.NAME_TAG)) {
            val item = ItemStack(material)
            assertEquals(CosmeticReasons.NO_BONE, cosmetics.equip(pet, player, item))
            assertEquals(1, item.amount)
        }
        val skins = checkNotNull(core.skins())
        assertTrue(skins.grant(pet, "calico"))
        assertEquals(null, skins.set(pet, player, "calico"))
        assertEquals(Cat.Type.CALICO, (core.control().body(pet) as Cat).catType)
        player.addAttachment(plugin, "manimals.admin.spawn", true)
        val reply = MaCommands(core, server).handle(player, "spawn cow holstein --profile farm").single()
        assertTrue("spawned" in reply, reply)
        val farm = checkNotNull(binder.loaded(spawned.last()))
        assertTrue(checkNotNull(core.control().body(farm)).uniqueId.toString() in reply, reply)

        fun verify() {
            val active = checkNotNull(binder.loaded(id))
            assertEquals("companion", active.profile.id)
            assertEquals(player.uniqueId, core.taming()?.owner(active))
            assertFalse(active.profile.allows("needs"))
            assertEquals("calico", active.skin)
            val wild = checkNotNull(binder.loaded(bird.id))
            assertEquals("ambient", wild.profile.id)
            assertEquals(ForagePolicy.VISUAL_FORAGE, wild.profile.forage)
            assertTrue(listOf("pet", "ownership", "card", "genetics").none(wild.profile::allows))
            assertEquals(bird.variant, wild.variant)
            assertTrue(director.anchor(wild.id) != null)
            val cow = checkNotNull(binder.loaded(farm.id))
            assertEquals("farm", cow.profile.id)
            assertEquals("holstein", cow.breed)
            assertFalse(pets.managed(cow.id))
            assertEquals(null, director.anchor(cow.id))
            assertTrue(listOf("genetics", "health", "products", "needs").all(cow.profile::allows))
            assertTrue(cow.genes.isNotEmpty())
            assertEquals(farm.genes, cow.genes)
            assertTrue("milk" in checkNotNull(core.species().get(cow.species)).products)
            assertTrue(core.control().health(cow) > 0)
        }
        verify()
        listOf<Animal>(pet, bird, farm).forEach {
            val body = checkNotNull(core.control().body(it))
            binder.release(body)
            binder.bind(body)
            assertEquals(it.id, binder.get(body)?.id)
        }
        repeat(3) { drain() }
        verify()
    }

    @Test
    fun `the market cat keeps its natural coat through adoption and rebind`() {
        val catFile = plugin.dataFolder.resolve("species/cat.yml")
        val bundled = checkNotNull(javaClass.getResource("/content/species/cat.yml")).readText()
        catFile.writeText(bundled.replace("  vanilla_tabby: { weight: 3 }", ""))
        assertFalse(core.reload().failed)
        val result = core.populations().spawnPopulation("market").await()
        val id = checkNotNull(result.id) { result.reason.toString() }
        val stray = checkNotNull(binder.loaded(id))
        val body = core.control().body(stray) as Cat
        assertFalse(stray.profile.allows("skins"))
        assertEquals("vanilla_red", stray.variant)
        assertEquals(Cat.Type.RED, body.catType)
        val first = grant("first").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, first).await().outcome)
        player.teleport(body.location)
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, pets.adopt(player, id, "companion").await().outcome)
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, first).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.adopt(player, id, "companion").await().outcome)
        assertEquals(Cat.Type.RED, body.catType)
        binder.release(body)
        binder.bind(body)
        assertEquals(id, binder.get(body)?.id)
        assertEquals(Cat.Type.RED, body.catType)
    }

    @Test
    fun `manual farm admission respects species spawn and entry restrictions`() {
        val commands = MaCommands(core, server)
        val spawn = "spawn cow --at ${world.name},4,100,4 --profile"
        commands.handle(server.consoleSender, "$spawn stray")
        assertEquals(SpawnFailure.INVALID, failures.single())
        assertTrue(spawned.isEmpty())
        for (blocked in listOf(ProfileAction.SPAWN, ProfileAction.ENTER)) {
            val restriction =
                core.profiles().restrict { profile, action, at ->
                    profile.id != "farm" || action != blocked || at.blockX != 4
                }
            restriction.use {
                val reply = commands.handle(server.consoleSender, "$spawn farm").single()
                assertTrue("cannot spawn" in reply, reply)
                assertEquals(SpawnFailure.DENIED, failures.last())
                assertTrue(spawned.isEmpty())
            }
        }
        val reply = commands.handle(server.consoleSender, "$spawn farm holstein yield=1.2").single()
        assertTrue("spawned" in reply, reply)
        val cow = checkNotNull(binder.loaded(spawned.single()))
        assertEquals("farm", cow.profile.id)
        assertEquals("holstein", cow.breed)
        assertEquals(1.2, (cow.genes["yield"] as Gene.Number).value, 1e-9)
    }
}
