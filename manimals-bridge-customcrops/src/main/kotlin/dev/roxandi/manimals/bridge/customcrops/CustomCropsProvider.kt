package dev.roxandi.manimals.bridge.customcrops

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.Crop
import dev.roxandi.manimals.api.providers.CropProvider
import net.momirealms.customcrops.api.CustomCropsAPI
import net.momirealms.customcrops.api.core.block.BreakReason
import net.momirealms.customcrops.api.core.block.CropBlock
import net.momirealms.customcrops.api.core.world.ChunkPos
import net.momirealms.customcrops.api.core.world.CustomCropsBlockState
import net.momirealms.customcrops.api.core.world.CustomCropsChunk
import net.momirealms.customcrops.api.core.world.Pos3
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.inventory.EquipmentSlot
import kotlin.math.floor

/** The namespace of the content references and the id of the provider. */
internal const val NAMESPACE = "customcrops"

/** The blocks a hoe turns into the farmland of the plugin. */
private val TILLABLE =
    setOf(
        Material.DIRT,
        Material.GRASS_BLOCK,
        Material.PODZOL,
        Material.COARSE_DIRT,
        Material.ROOTED_DIRT,
    )

// The game grows a crop by points; one mouthful of manure is one point.
// TODO(Q-104): a number of balance, which belongs to the numbers of the bridge in config.
private const val POINTS = 1

private const val CHUNK = 16.0

/**
 * The plantings of CustomCrops from the world data of the plugin (R-BRG-05). A crop is a [CropBlock] state of its
 * world, so nothing of the Minecraft world is scanned: the loaded chunks of the radius are walked instead.
 */
internal class CustomCropsProvider(
    private val glue: CustomCropsGlue,
) : CropProvider {
    override val id: NamespacedId = NamespacedId.of(NAMESPACE)

    override fun cropsAround(
        center: Location,
        radius: Double,
    ): List<Crop> {
        val world = if (radius < 0) null else glue.api().getCustomCropsWorld(center.world)
        if (world == null) return emptyList()
        val loaded = world.bukkitWorld()
        val found = ArrayList<Crop>()
        val reach = radius * radius
        for (x in chunkRange(center.x, radius)) {
            for (z in chunkRange(center.z, radius)) {
                if (!Bukkit.isOwnedByCurrentRegion(loaded, x, z)) continue
                val chunk = world.getLoadedChunk(ChunkPos.of(x, z)).orElse(null) ?: continue
                collect(chunk, loaded, center, reach, found)
            }
        }
        return found
    }

    override fun cropAt(block: Block): Crop? {
        val pos = Pos3.from(block.location)
        val world = glue.api().getCustomCropsWorld(block.world) ?: return null
        return world.getLoadedBlockState(pos).orElse(null)?.let { cropAt(block.world, pos, it) }
    }

    override fun eat(crop: Crop): Boolean {
        // The API breaks a planting for an entity that is not a player, with the drops and the actions of a break.
        glue.api().simulatePlayerBreakCrop(null, EquipmentSlot.HAND, crop.block.location, BreakReason.CUSTOM)
        return true
    }

    override fun fertilize(crop: Crop): Boolean {
        if (crop.ripe) return false
        glue.api().addPointToCrop(crop.block.location, POINTS)
        return true
    }

    override fun till(block: Block): Boolean {
        if (block.type !in TILLABLE) return false
        block.type = Material.FARMLAND
        return true
    }

    private fun collect(
        chunk: CustomCropsChunk,
        world: World,
        center: Location,
        reach: Double,
        found: MutableList<Crop>,
    ) {
        val at = chunk.chunkPos()
        chunk.sections().forEach { section ->
            section.blockMap().forEach { (pos, state) ->
                val crop = cropAt(world, pos.toPos3(at), state) ?: return@forEach
                if (crop.block.location.distanceSquared(center) <= reach) found += crop
            }
        }
    }

    // A state of a crop: its planting, the point it grew to and its name as `provider:id` for the mouthful.
    private fun cropAt(
        world: World,
        pos: Pos3,
        state: CustomCropsBlockState,
    ): Crop? {
        val block = state.type() as? CropBlock ?: return null
        return block.config(state)?.let { config ->
            val planting = world.getBlockAt(pos.x(), pos.y(), pos.z())
            Crop(planting, reference(block.id(state)), block.point(state) >= config.maxPoints())
        }
    }

    private fun reference(id: String): String = if (':' in id) id else "$NAMESPACE:$id"

    private fun chunkRange(
        coordinate: Double,
        radius: Double,
    ): IntRange = floor((coordinate - radius) / CHUNK).toInt()..floor((coordinate + radius) / CHUNK).toInt()
}
