package dev.roxandi.manimals.modules

import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.engine.config.ModuleSettings
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import java.nio.file.Files
import java.nio.file.Path

internal fun ContentSnapshot.settings(folder: Path?): MapNode? {
    if (this is ModuleSettings) return moduleSettings
    // Standalone module hosts may supply only a revision.
    val file = folder?.resolve("config.yml")?.takeIf(Files::isRegularFile)
    return file?.let { YamlLoader.load("config.yml", Files.readString(it)).root as? MapNode }
}
