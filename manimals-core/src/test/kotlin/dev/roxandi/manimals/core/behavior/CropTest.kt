package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.Crop
import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.testkit.FakeItemProvider
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Mob
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val HUNGER = NamespacedId.of("hunger")

private const val TOMATO = "customcrops:tomato"

private const val PLUGIN = "CustomCrops"

/** The behavior of the test: an idle animal that does [trigger] when it is petted. */
private fun behavior(trigger: String) =
    """
    regions:
      activity:
        initial: idle
        states:
          idle: {}
    triggers:
      - { on: petted, do: [ "$trigger" ] }
    """

/** The plantings of a test, which only remember what was asked of them (R-BRG-05). */
private class FakeCrops(
    val cropList: MutableList<Crop> = mutableListOf(),
) : CropProvider {
    override val id: NamespacedId = NamespacedId.of("customcrops")

    /** A planting the animal cannot take, though it is ripe. */
    var eats: Boolean = true

    val eaten = mutableListOf<Crop>()
    val fertilized = mutableListOf<Crop>()
    val tilled = mutableListOf<Block>()

    override fun cropsAround(
        center: Location,
        radius: Double,
    ): List<Crop> = cropList

    override fun cropAt(block: Block): Crop? =
        cropList.firstOrNull { it.block.x == block.x && it.block.y == block.y && it.block.z == block.z }

    override fun eat(crop: Crop): Boolean {
        if (!eats) return false
        eaten += crop
        cropList -= crop
        return true
    }

    override fun fertilize(crop: Crop): Boolean {
        fertilized += crop
        return true
    }

    override fun till(block: Block): Boolean {
        tilled += block
        return true
    }
}

/**
 * R-BRG-05: `@crop` and the mechanics of the crop bridge, and the crops that are food through the item tags without
 * the bridge at all.
 */
@Tag("R-BRG-05")
class CropTest {
    private var rig: BehaviorRig? = null

    /** The report of the last [open]. */
    private lateinit var report: LoadReport

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun open(
        trigger: String,
        crops: FakeCrops? = null,
        plugins: (String) -> Boolean = { it == PLUGIN },
        needs: String? = "hunger: { diet: ['#herbivore'] }",
        prepare: (BehaviorRig) -> Unit = {},
    ): BehaviorRig {
        val extra = needs?.let { "needs:\n  $it\n" }.orEmpty()
        val rig =
            BehaviorRig(
                mutableMapOf(
                    "species/cow.yml" to
                        horse(
                            behavior(trigger),
                            extra,
                        ),
                    "tags/items.yml" to "crops: [ $TOMATO ]\n",
                    "tags/diet.yml" to "herbivore: [crops]\n",
                    "profiles/visual.yml" to
                        "capabilities: {behavior: true, feeding: true}\npolicies: {forage: visual-forage}",
                ),
                plugins = plugins,
            ).also { this.rig = it }
        if (crops != null) rig.registries.cropProviders.register(crops)
        prepare(rig)
        report = rig.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        return rig
    }

    private fun hungerOf(
        rig: BehaviorRig,
        body: Mob,
    ): Double = checkNotNull(rig.binder.get(body)).needs[HUNGER] ?: 0.0

    private fun petted(rig: BehaviorRig): Mob {
        val body = rig.spawn("cow")
        rig.control().setNeeds(checkNotNull(rig.binder.get(body)), mapOf(HUNGER to 10.0))
        rig.run()
        rig.effects.done.clear()
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run(10)
        rig.effects.tickGoals()
        return body
    }

    private fun crop(
        rig: BehaviorRig,
        x: Int,
        y: Int,
        z: Int,
        ripe: Boolean = true,
    ): Crop = Crop(rig.world.getBlockAt(x, y, z).apply { type = Material.WHEAT }, TOMATO, ripe)

    @Test
    fun `the nearest ripe planting is eaten and feeds the animal`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @crop{r=4}", planned)
        planned.cropList += crop(rig, 0, 5, 2)
        planned.cropList += crop(rig, 1, 5, 3, ripe = false)

        val body = petted(rig)

        assertEquals(listOf(TOMATO), planned.eaten.map { it.id }, report.diagnostics.toString() + rig.logs)
        assertTrue(hungerOf(rig, body) > 10.0, "a mouthful of the crop raises the hunger")
    }

    @Test
    fun `an unripe planting is left alone`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @crop{r=4}", planned)
        planned.cropList += crop(rig, 0, 5, 2, ripe = false)

        petted(rig)

        assertTrue(planned.eaten.isEmpty())
    }

    @Test
    fun `the manure of the animal reaches an unripe planting`() {
        val planned = FakeCrops()
        val rig = open("fertilize @crop{r=4, ripe=false}", planned)
        planned.cropList += crop(rig, 0, 5, 2, ripe = false)

        petted(rig)

        assertEquals(listOf(false), planned.fertilized.map { it.ripe })
    }

    @Test
    fun `the ground of a block targeter is tilled`() {
        val planned = FakeCrops()
        val rig = open("till @block{type=dirt, r=4}", planned)
        val body = rig.spawn("cow")
        val ground = rig.world.getBlockAt(0, body.location.blockY - 1, 0).apply { type = Material.DIRT }
        rig.run()

        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run(10)

        assertEquals(
            listOf(Triple(ground.x, ground.y, ground.z)),
            planned.tilled.map { Triple(it.x, it.y, it.z) },
        )
    }

    @Test
    fun `the crop words are warned about without the plugin`() {
        open("eat_crop @crop{r=4}", plugins = { false })

        assertTrue(
            report.diagnostics.any { it.code == DiagnosticCode.MISSING_PLUGIN && PLUGIN in it.message },
            report.diagnostics.toString(),
        )
    }

    @Test
    fun `a crop item is food through the tags without any crop bridge`() {
        val rig =
            open("eat_crop @crop{r=4}", plugins = { false }) {
                it.registries.itemProviders.register(FakeItemProvider("customcrops", setOf("tomato")))
            }

        val body = rig.spawn("cow")
        rig.control().setNeeds(checkNotNull(rig.binder.get(body)), mapOf(HUNGER to 10.0))
        val player = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 0.0, 5.0, 0.0))
        player.inventory.setItemInMainHand(
            checkNotNull(
                rig.registries.itemProviders
                    .get("customcrops")
                    ?.item("tomato", 1),
            ),
        )

        rig.mock.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND))

        assertTrue(
            rig.registries.cropProviders
                .all()
                .isEmpty(),
            "no bridge is registered",
        )
        assertTrue(hungerOf(rig, body) > 10.0, "the item of the other plugin is food by its tag")
    }

    @Test
    fun `the target block that is no planting is eaten by nobody`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @block{type=dirt, r=4}", planned)
        val ground = rig.world.getBlockAt(0, 4, 0).apply { type = Material.DIRT }

        petted(rig)

        assertTrue(planned.eaten.isEmpty(), "a block that is no planting is no mouthful")
        assertEquals(Material.DIRT, ground.type)
    }

    @Test
    fun `a planting the animal cannot take is not a mouthful`() {
        val planned = FakeCrops().apply { eats = false }
        val rig = open("eat_crop @crop{r=4}", planned)
        planned.cropList += crop(rig, 0, 5, 2)

        petted(rig)

        assertTrue(planned.eaten.isEmpty())
    }

    @Test
    fun `an unripe planting is not eaten even when it is the target`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @crop{r=4, ripe=false}", planned)
        planned.cropList += crop(rig, 0, 5, 2, ripe = false)

        petted(rig)

        assertTrue(planned.eaten.isEmpty())
    }

    @Test
    fun `a planting beyond the radius is not the target`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @crop{r=2}", planned)
        planned.cropList += crop(rig, 4, 5, 4)

        petted(rig)

        assertTrue(planned.eaten.isEmpty())
    }

    @Test
    fun `a block that is no planting takes no manure`() {
        val planned = FakeCrops()
        val rig = open("fertilize @block{type=dirt, r=4}", planned)

        petted(rig)

        assertTrue(planned.fertilized.isEmpty())
    }

    @Test
    fun `visual policy and a region denial independently leave the crop intact`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @crop{r=4}", planned)
        planned.cropList += crop(rig, 0, 5, 2)
        rig.binder
            .policies
            .restrict { _, action, at ->
                action != dev.roxandi.manimals.api.ProfileAction.EDIT || at.blockZ != 2
            }.use { petted(rig) }
        assertTrue(planned.eaten.isEmpty())
        val body = rig.spawn("cow")
        assertTrue(rig.binder.policies.change(checkNotNull(rig.binder.get(body)), "visual"))
        rig.run()
        rig.behaviors.raise(body, BehaviorEvent("petted"))
        rig.run(10)
        assertTrue(planned.eaten.isEmpty())
    }

    @Test
    fun `disabled feeding leaves ripe crops intact`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @crop{r=4}", planned)
        planned.cropList += crop(rig, 0, 5, 2)
        rig.feedingEnabled = false
        petted(rig)
        assertTrue(planned.eaten.isEmpty())
    }

    @Test
    fun `an animal without a diet eats its crop without a mouthful`() {
        val planned = FakeCrops()
        val rig = open("eat_crop @crop{r=4}", planned, needs = null)
        planned.cropList += crop(rig, 0, 5, 2)

        val body = petted(rig)

        assertEquals(listOf(TOMATO), planned.eaten.map { it.id })
        assertEquals(10.0, hungerOf(rig, body), 1e-9)
    }

    @Test
    fun `the crop words of a bridge that is off do nothing and say so once`() {
        val rig = open("eat_crop @crop{r=4}")

        petted(rig)

        assertTrue(
            rig.logs.any { "does nothing without the bridge of $PLUGIN" in it },
            rig.logs.toString(),
        )
    }

    @Test
    fun `a crop targeter without a bridge finds nobody`() {
        val rig = open("sound{s=a} @crop{r=4}")

        petted(rig)

        assertTrue(rig.effects.done.none { it.startsWith("sound a") }, rig.effects.done.toString())
    }
}
