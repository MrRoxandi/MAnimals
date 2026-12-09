package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.engine.config.FileOrigin
import java.net.URI
import java.nio.file.FileSystem
import java.nio.file.FileSystems
import java.nio.file.Path

/**
 * The content that ships in the jar of the plugin, under `content/`: the first layer, which the files of the server
 * replace one by one. Outside a jar, which the tests use, it reads the folder itself.
 */
public class BuiltinContentSource : ContentSource {
    public override fun files(): List<ContentFile> {
        val url = BuiltinContentSource::class.java.classLoader.getResource(ROOT)
        return when {
            url == null -> {
                emptyList()
            }

            url.protocol != "jar" -> {
                DirectoryContentSource(Path.of(url.toURI()), FileOrigin.BUILTIN).files()
            }

            else -> {
                val jar = URI.create(url.toString().substringBefore("!/"))
                FileSystems.newFileSystem(jar, emptyMap<String, Any>()).use(::read)
            }
        }
    }

    private fun read(fs: FileSystem): List<ContentFile> =
        DirectoryContentSource(fs.getPath("/$ROOT"), FileOrigin.BUILTIN).files()

    private companion object {
        const val ROOT = "content"
    }
}
