package dev.roxandi.manimals.bridge.customcrops

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.Crop
import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.testkit.FakeRegistries
import org.bukkit.Location
import org.bukkit.block.Block
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private class RecordingCrops : CropProvider {
    override val id: NamespacedId = NamespacedId.of("customcrops")

    override fun cropsAround(
        center: Location,
        radius: Double,
    ): List<Crop> = emptyList()

    override fun cropAt(block: Block): Crop? = null

    override fun eat(crop: Crop): Boolean = false

    override fun fertilize(crop: Crop): Boolean = false

    override fun till(block: Block): Boolean = false
}

@Tag("R-BRG-05")
class CustomCropsBridgeTest {
    @Test
    fun `the module registers its provider under the word of the content`() {
        val registries = FakeRegistries()
        val provider = RecordingCrops()

        CustomCropsBridge { provider }.onLoad(registries)

        assertEquals(listOf("customcrops"), registries.cropProviders.all().map { it.id.path })
        assertEquals(NamespacedId.of("bridge/customcrops"), CustomCropsBridge { provider }.id)
    }
}
