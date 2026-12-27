package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StoredAnimal
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.modules.storage.StorageModule
import dev.roxandi.manimals.testkit.FakeModelBackend
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.PigMock
import java.util.UUID

class ModelReadinessTest {
    @Test
    @Tag("MA-S12")
    fun `storage retries a declined release and reconciles a previous spawn without the backend`() {
        val server = MockBukkit.mock(PetServer())
        try {
            val world = FarmWorld(server).also(server::addWorld)
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            val core = plugin.core
            val table = checkNotNull(core.storedAnimals())
            val at = world.spawnLocation
            val player = server.addPlayer()
            player.teleport(at)
            val pack = UUID(1, 2)
            plugin.dataFolder.resolve("config.yml").writeText("model_readiness: { pack_id: '$pack' }")
            assertFalse(core.reload().failed)
            core.models =
                object : ModelBackend by FakeModelBackend() {
                    override fun hasModel(model: NamespacedId) = true
                }
            val token = UUID(1, 3)
            val bird = NamespacedId.of("pigeon")
            val saved = Individual(UUID(1, 4), bird, "rock", 2, emptyMap())
            val item = ItemStack(Material.SADDLE)
            val meta = item.itemMeta
            meta.persistentDataContainer.set(NamespacedKey(plugin, "stored"), PersistentDataType.STRING, "$token")
            item.itemMeta = meta
            val body =
                object : PigMock(server, UUID(1, 5)) {
                    var added = false

                    override fun isValid(): Boolean = added && super.isValid()

                    override fun setVisibleByDefault(visible: Boolean) = Unit

                    override fun spawnAt(location: Location): Boolean = error("declined pack")
                }
            body.location = at
            body.persistentDataContainer.set(NamespacedKey("manimals", "carrier"), PersistentDataType.BOOLEAN, true)
            IndividualCodec().write(body.persistentDataContainer, saved)
            val storage = StorageModule(core, plugin, load = { _, _ -> body }, spawn = core::spawnStored)
            assertTrue(table.put(StoredAnimal(token, player.uniqueId, bird, null, byteArrayOf(1), 0)))
            PlayerResourcePackStatusEvent(player, pack, PlayerResourcePackStatusEvent.Status.DECLINED).callEvent()
            assertNull(storage.release(item, at))
            assertNull(checkNotNull(table.get(token)).pending)
            assertNull(core.animals().loaded(saved.id))

            val key = "${body.uniqueId}:${world.uid}:${at.chunk.x}:${at.chunk.z}:spawning"
            assertTrue(table.claim(token, null, key))
            body.added = true
            server.registerEntity(body)
            core.models = null
            assertEquals(saved.id, storage.release(item, at)?.id)
            assertTrue(body.isValid && body.isInvisible)
            assertNull(table.get(token))
        } finally {
            MockBukkit.unmock()
        }
    }

    @Test
    @Tag("MA-S01")
    fun `the cat needs no pack and the four pigeon assets follow their own breeds`() {
        assertThrows(ClassNotFoundException::class.java) {
            MAnimalsPlugin::class.java.classLoader.loadClass("kr.toxicity.model.api.BetterModel")
        }
        val server = MockBukkit.mock(PetServer())
        try {
            val world = FarmWorld(server).also(server::addWorld)
            val plugin = MockBukkit.load(MAnimalsPlugin::class.java)
            assertTrue(plugin.isEnabled)
            val core = plugin.core
            assertNull(core.models)
            val player = server.addPlayer()
            val at = world.spawnLocation
            player.teleport(at)
            val cat = NamespacedId.of("cat")
            val bird = NamespacedId.of("pigeon")
            val readiness = core.modelReadiness()
            assertEquals(ModelStatus.VANILLA, readiness.check(cat, null, player.uniqueId))
            assertNotNull(core.spawner().spawn(cat, at))
            assertEquals(ModelStatus.BACKEND_UNAVAILABLE, readiness.check(bird, "rock", player.uniqueId))
            assertNull(core.spawner().spawn(bird, at, "rock"))
            assertFalse(world.entities.any { it is PigMock && it.isValid })
            val pack = UUID(1, 2)
            plugin.dataFolder.resolve("config.yml").writeText("model_readiness: { pack_id: '$pack' }")
            assertFalse(core.reload().failed)
            val models = FakeModelBackend()
            val assets = mutableSetOf("pigeon_rock", "pigeon_silver", "pigeon_fantail", "pigeon_pied")
            core.models =
                object : ModelBackend by models {
                    override fun hasModel(model: NamespacedId) = model.path in assets

                    override fun spawnTracker(
                        entity: Entity,
                        model: NamespacedId,
                    ): ModelTracker? = models.spawnTracker(entity, NamespacedId.of("test_bird"))
                }
            val commands = MaCommands(core, server)
            player.addAttachment(plugin, "manimals.admin.doctor", true)
            val before = commands.handle(player, "doctor")
            assertTrue(before.any { "viewer=UNKNOWN" in it })
            assertTrue(before.any { "resend" in it })
            PlayerResourcePackStatusEvent(
                player,
                pack,
                PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED,
            ).callEvent()
            for (breed in listOf("rock", "fantail")) {
                assertEquals(ModelStatus.READY, readiness.check(bird, breed, player.uniqueId))
                assertNotNull(core.spawner().spawn(bird, at, breed))
            }
            assets.remove("pigeon_pied")
            assertEquals(ModelStatus.MISSING_TEXTURES, readiness.check(bird, "fantail", player.uniqueId))
            assertEquals(ModelStatus.READY, readiness.check(bird, "rock", player.uniqueId))
            val lines = commands.handle(server.consoleSender, "validate --profile companion")
            val issue = lines.single { "model_readiness manimals:pigeon_pied:" in it }
            assertTrue("MISSING_TEXTURES" in issue && "species/pigeon.yml:" in issue, issue)
            assertTrue("reload" in issue, issue)
            assertTrue(commands.handle(player, "doctor").any { "viewer=READY" in it })
        } finally {
            MockBukkit.unmock()
        }
    }
}
