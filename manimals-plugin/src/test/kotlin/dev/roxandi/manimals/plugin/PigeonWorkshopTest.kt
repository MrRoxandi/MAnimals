package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.Fixtures
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Pig
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("validateContent")
internal class PigeonWorkshopTest : CompanionFixture() {
    private val router by lazy { commands(core, server) }
    private val visibility = mutableListOf<Boolean>()
    private val species = NamespacedId.of("workshop_pigeon")

    override fun startCore() {
        plugin.dataFolder.resolve("config.yml").writeText("model_readiness: { pack_id: '$pack' }")
    }

    @Test
    fun `the six cube tutorial loads both clips from the files a beginner installs`() {
        installFiles("first-bird")
        enable { appearanceModules(it) }
        val report = core.reload()
        assertTrue(report.diagnostics.isEmpty(), report.diagnostics.toString())
        val bird = checkNotNull(report.snapshot).species.getValue(NamespacedId.of("workshop_bird"))
        val profile = checkNotNull(bird.profile)
        assertEquals("rest", profile.roles["ground.idle"])
        assertEquals("scan", profile.layers.getValue("look_around").clip)
    }

    // CompanionFixture restores only the built-in pigeon as a carrier.
    override fun load(
        data: ByteArray,
        at: Location,
    ): Mob {
        val saved = super.load(data, at)
        return create(at, Pig::class.java).apply {
            saved.persistentDataContainer.copyTo(persistentDataContainer, true)
            persistentDataContainer.set(NamespacedKey("manimals", "carrier"), PersistentDataType.BOOLEAN, true)
        }
    }

    private fun installFiles(
        folder: String,
        gestures: Boolean = false,
    ) {
        val workshop = Fixtures.all().filterKeys { it.startsWith("$folder/") }
        for ((path, text) in workshop) {
            val name = path.substringAfter('/')
            if (!gestures && name.startsWith("modules/")) continue
            val target = plugin.dataFolder.resolve(name)
            target.parentFile.mkdirs()
            target.writeText(text)
        }
    }

    private fun activate(gestures: Boolean = false): Animal {
        installFiles("pigeon-workshop", gestures)
        enable { appearanceModules(it) }
        installModels()
        val validation = router.handle(server.consoleSender, "validate")
        assertTrue("manimals:workshop_pigeon × brass_band: +" in validation, validation.toString())
        assertTrue("manimals:pigeon × brass_band: -" in validation, validation.toString())
        val report = core.reload()
        assertTrue(report.diagnostics.isEmpty(), report.diagnostics.toString())
        val grant = listOf("grant", player.name, species.path, "lesson-1", "workshop")
        assertTrue(router.animals(player, grant).isNotEmpty())
        assertTrue(collection().isEmpty())
        other.addAttachment(plugin, "manimals.admin.grant", true)
        router.animals(other, grant)
        repeat(5) { drain() }
        val id = collection().single().id
        router.animals(player, listOf("pets"))
        repeat(5) { drain() }
        assertTrue(generateSequence(player::nextMessage).any { id.toString() in it && species.value in it })
        val activate = listOf("activate", id.toString())
        router.animals(player, activate)
        repeat(5) { drain() }
        assertNull(binder.loaded(id))
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        router.animals(player, activate)
        repeat(5) { drain() }
        val bird = checkNotNull(binder.loaded(id)) { generateSequence(player::nextMessage).joinToString() }
        assertEquals(species, bird.species)
        assertEquals(player.uniqueId, core.taming()?.owner(bird))
        return bird
    }

    private fun installModels() {
        val models = FakeModelBackend()
        core.models =
            object : ModelBackend by models {
                private lateinit var body: Entity

                override fun hasModel(model: NamespacedId) = model.path == "pigeon_rock"

                override fun listBones(model: NamespacedId) = setOf("part#band/brass", "hit#head", "hit#body")

                override fun spawnTracker(
                    entity: Entity,
                    model: NamespacedId,
                ): ModelTracker? {
                    assertEquals("pigeon_rock", model.path)
                    body = entity
                    return models.spawnTracker(entity, NamespacedId.of("test_bird"))
                }

                override fun setPartVisible(
                    tracker: ModelTracker,
                    bone: String,
                    visible: Boolean,
                ) {
                    if (bone == "part#band/brass") visibility += visible
                }

                override fun boneWorldTransform(
                    tracker: ModelTracker,
                    bone: String,
                ): ModelTransform {
                    val at = body.location
                    val pivot =
                        when (bone) {
                            "hit#head" -> Vec3(at.x, at.y + 9.7 / 16, at.z - 3.7 / 16)
                            "hit#body" -> Vec3(at.x, at.y + 5.0 / 16, at.z)
                            else -> error("Unexpected hit anchor: $bone")
                        }
                    return ModelTransform(pivot)
                }
            }
    }

    @Test
    @Tag("R-COS-03")
    fun `only the owner can equip and recover the brass band with RP disabled`() {
        val bird = activate()
        assertTrue(core.modules().all().none { it.id.path == "rp-interactions" })
        val cosmetics = checkNotNull(core.cosmetics())
        val equip = listOf("equip", bird.id.toString())
        other.inventory.setItemInMainHand(ItemStack(Material.GOLD_NUGGET))
        router.animals(other, equip)
        assertTrue(cosmetics.worn(bird).isEmpty())
        assertEquals(1, other.inventory.itemInMainHand.amount)
        player.inventory.setItemInMainHand(ItemStack(Material.GOLD_NUGGET, 2))
        router.animals(player, equip)
        assertEquals(listOf("brass_band"), cosmetics.worn(bird)["band"])
        assertTrue(visibility.last())
        assertEquals(1, player.inventory.itemInMainHand.amount)
        router.animals(player, listOf("unequip", bird.id.toString(), "band"))
        assertTrue(cosmetics.worn(bird)["band"].isNullOrEmpty())
        assertFalse(visibility.last())
        val nuggets = player.inventory.all(Material.GOLD_NUGGET)
        assertEquals(2, nuggets.values.sumOf { it.amount })
    }

    @Test
    @Tag("R-RP-02")
    fun `optional gestures require the matching hit anchor`() {
        val bird = activate(gestures = true)
        val body = checkNotNull(core.control().body(bird))
        generateSequence(player::nextMessage).toList()

        fun click(
            item: Material,
            point: Vector,
        ): String {
            player.inventory.setItemInMainHand(ItemStack(item))
            PlayerInteractAtEntityEvent(player, body, point).callEvent()
            return generateSequence(player::nextMessage).joinToString()
        }
        // The 0.45-block carrier faces -Z in this rest pose. Both clicks land on its top face.
        val centre = Vector(0.0, 0.45, 0.0)
        val front = Vector(0.0, 0.45, -0.20)
        assertTrue("Aim" in click(Material.FEATHER, centre))
        assertTrue("pets the animal (head)" in click(Material.FEATHER, front))
        repeat(30) { drain() }
        assertTrue("brushes the animal (body)" in click(Material.BRUSH, centre))
    }
}
