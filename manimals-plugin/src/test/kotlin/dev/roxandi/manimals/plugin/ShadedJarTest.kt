package dev.roxandi.manimals.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.File
import java.lang.reflect.Proxy
import java.net.URLClassLoader
import java.util.zip.ZipFile

private const val ENGINE = "dev.roxandi.manimals.engine"

/** The relocated libraries must work, not only be present: JEXL finds some of its own classes by name. */
class ShadedJarTest {
    private val jar = File(checkNotNull(System.getProperty("plugin.jar")) { "run this test with Gradle" })

    @Test
    fun `an expression runs on the relocated JEXL of the plugin jar`() {
        // Only the jar and the Kotlin stdlib, which Paper adds on a server: nothing of the test classpath.
        val urls = arrayOf(jar.toURI().toURL(), Unit::class.java.protectionDomain.codeSource.location)
        URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).use { loader ->
            assertThrows(ClassNotFoundException::class.java) { loader.loadClass("org.apache.commons.jexl3.JexlEngine") }

            fun type(name: String) = loader.loadClass(name)

            fun fake(
                name: String,
                answer: Any?,
            ) = Proxy.newProxyInstance(loader, arrayOf(type(name))) { _, _, _ -> answer }

            val function = "kotlin.jvm.functions.Function1"
            val registry = type("$ENGINE.expr.FunctionRegistry")
            val clock = type("$ENGINE.time.GameClock")
            val compiler =
                type("$ENGINE.expr.ExpressionCompiler")
                    .getConstructor(registry, clock, Map::class.java, type(function))
                    .newInstance(
                        registry.getConstructor(type(function)).newInstance(fake(function, false)),
                        fake("$ENGINE.time.GameClock", 0L),
                        emptyMap<String, Any>(),
                        fake(function, null),
                    )
            val position = type("dev.roxandi.manimals.libs.quill.core.SourcePos")
            val at =
                position
                    .getConstructor(String::class.java, Int::class.java, Int::class.java)
                    .newInstance("test.yml", 1, 1)
            val diagnostics = mutableListOf<Any>()
            val condition =
                compiler.javaClass
                    .getMethod("condition", String::class.java, position, List::class.java)
                    .invoke(compiler, "mood in [calm] & min(1, 2) in [1]", at, diagnostics)

            assertEquals(emptyList<Any>(), diagnostics.map { it.toString() })
            val context = "$ENGINE.expr.ConditionContext"
            val result =
                condition.javaClass
                    .getMethod("evaluate", type(context), Any::class.java)
                    .invoke(condition, fake(context, "calm"), false)
            assertEquals(true, result)
        }
    }

    @Test
    fun `the jar does not register JEXL as a script engine of the server`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use {
            assertNull(it.getResource("META-INF/services/javax.script.ScriptEngineFactory"))
        }
    }

    @Test
    fun `the API of CraftEngine is compiled against but not packed into the jar`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("net.momirealms.craftengine.core.item.ItemManager")
            }
            // The bridge itself is in the jar; only the API of its plugin is not.
            loader.loadClass("dev.roxandi.manimals.bridge.craftengine.CraftEngineBridge")
        }
        ZipFile(jar).use { zip ->
            val foreign =
                zip
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .filter { it.startsWith("net/momirealms/") }
                    .toList()
            assertEquals(emptyList<String>(), foreign)
        }
    }

    @Test
    fun `the API of RoseLoot is compiled against but not packed into the jar`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("dev.rosewood.roseloot.api.RoseLootAPI")
            }
            loader.loadClass("dev.roxandi.manimals.bridge.roseloot.RoseLootBridge")
        }
        ZipFile(jar).use { zip ->
            val foreign =
                zip
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .filter { it.startsWith("dev/rosewood/") }
                    .toList()
            assertEquals(emptyList<String>(), foreign)
        }
    }

    @Test
    fun `nothing of RealisticSeasons is packed into the jar`() {
        // The plugin publishes no artifact, so the bridge reaches it reflectively by the name of its API class.
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("me.casperge.realisticseasons.api.SeasonsAPI")
            }
            loader.loadClass("dev.roxandi.manimals.bridge.realisticseasons.RealisticSeasonsBridge")
        }
        ZipFile(jar).use { zip ->
            val foreign =
                zip
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .filter { it.startsWith("me/casperge/") }
                    .toList()
            assertEquals(emptyList<String>(), foreign)
        }
    }

    @Test
    fun `the API of CustomCrops is compiled against but not packed into the jar`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("net.momirealms.customcrops.api.CustomCropsAPI")
            }
            loader.loadClass("dev.roxandi.manimals.bridge.customcrops.CustomCropsBridge")
        }
        ZipFile(jar).use { zip ->
            val foreign =
                zip
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .filter { it.startsWith("net/momirealms/customcrops/") }
                    .toList()
            assertEquals(emptyList<String>(), foreign)
        }
    }

    @Test
    fun `cloud is in the jar under our name`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            assertThrows(ClassNotFoundException::class.java) { loader.loadClass("org.incendo.cloud.CommandManager") }
            loader.loadClass("dev.roxandi.manimals.libs.cloud.CommandManager")
        }
    }
}
