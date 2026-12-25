package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

/** Separate overrides leave comments, templates and bundled definitions intact. */
internal class CosmeticTuning(
    root: Path,
) {
    private val file = root.resolve("data/cosmetic-fits.properties")

    private fun load(): Properties =
        Properties().also { values ->
            try {
                Files.newInputStream(file).use(values::load)
            } catch (_: java.nio.file.NoSuchFileException) {
                // First use.
            } catch (e: IllegalArgumentException) {
                throw java.io.IOException("Invalid escapes in $file", e)
            }
        }

    fun read(): Map<String, Map<String, ModelTransform>> {
        val values = load()
        return values.stringPropertyNames().groupBy { it.substringBeforeLast(':') }.mapValues { (_, keys) ->
            keys.associate {
                it.substringAfterLast(':') to
                    requireNotNull(transform(values.getProperty(it).split(' '))) { "Invalid fit: $it" }
            }
        }
    }

    @Synchronized
    fun save(
        id: String,
        species: String,
        args: List<String>,
    ): Boolean {
        if (transform(args) == null) return false
        val values = load()
        values.setProperty("$id:$species", args.joinToString(" "))
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, "fits", ".tmp")
        try {
            Files.newOutputStream(temp).use { values.store(it, "cosmetic:species = x y z scale") }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
        return true
    }

    private fun transform(args: List<String>): ModelTransform? {
        val numbers = args.mapNotNull { it.toDoubleOrNull()?.takeIf { n -> n.toFloat().isFinite() } }
        if (args.size != COMPONENTS || numbers.size != COMPONENTS) return null
        val (x, y, z, scale) = numbers
        return if (scale.toFloat() > 0) ModelTransform(Vec3(x, y, z), scale = scale) else null
    }
}

private const val COMPONENTS = 4
