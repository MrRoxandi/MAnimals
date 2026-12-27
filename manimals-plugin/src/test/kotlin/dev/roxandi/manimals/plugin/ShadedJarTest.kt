package dev.roxandi.manimals.plugin

import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.lang.reflect.Proxy
import java.net.URLClassLoader
import java.util.zip.ZipFile

private const val ENGINE = "dev.roxandi.manimals.engine"

/** The relocated libraries must work, not only be present. */
class ShadedJarTest {
    private val jar = File(checkNotNull(System.getProperty("plugin.jar")) { "run this test with Gradle" })

    private fun loader(): URLClassLoader =
        URLClassLoader(
            arrayOf(jar.toURI().toURL(), Unit::class.java.protectionDomain.codeSource.location),
            ClassLoader.getPlatformClassLoader(),
        )

    @Test
    fun `an expression runs on the relocated JEXL of the plugin jar`() {
        loader().use { loader ->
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
                    .invoke(compiler, "1 < 2", at, diagnostics)

            assertEquals(emptyList<Any>(), diagnostics.map { it.toString() })
            val contextType = type("$ENGINE.expr.ConditionContext")
            val randomType = type("dev.roxandi.manimals.libs.quill.core.RandomSource")
            val random = Proxy.newProxyInstance(loader, arrayOf(randomType)) { _, _, _ -> 0.0 }
            val context =
                Proxy.newProxyInstance(loader, arrayOf(contextType)) { _, method, _ ->
                    when (method.name) {
                        "value" -> "calm"
                        "getRandom" -> random
                        else -> null
                    }
                }
            val result =
                condition.javaClass
                    .getMethod(
                        "evaluate",
                        type("dev.roxandi.manimals.libs.quill.expr.ExprContext"),
                        Any::class.java,
                    ).invoke(condition, context, false)
            assertEquals(true, result)
        }
    }

    @Test
    fun `the relocated YAML loader reads a file`() {
        loader().use { loader ->
            val yaml = loader.loadClass("dev.roxandi.manimals.libs.quill.core.YamlLoader")
            val instance = yaml.getField("INSTANCE").get(null)
            val result =
                yaml.getMethod("load", String::class.java, String::class.java).invoke(instance, "a.yml", "x: 1")
            val root = result.javaClass.getMethod("getRoot").invoke(result)
            assertEquals(true, root.toString().contains("x"))
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("org.snakeyaml.engine.v2.api.LoadSettings")
            }
        }
    }

    @Test
    fun `the runtime libraries are packed once`() {
        ZipFile(jar).use { zip ->
            val names =
                zip
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .toList()
            val duplicates = names.groupBy { it }.filterValues { it.size > 1 }.keys
            assertEquals(emptySet<String>(), duplicates)
            assertTrue(names.any { it.startsWith("com/github/shynixn/mccoroutine/") })
            assertTrue(names.any { it.startsWith("kotlinx/coroutines/") })
            assertTrue(names.any { it.startsWith("dev/roxandi/manimals/libs/quill/") })
            assertTrue(names.any { it.startsWith("dev/roxandi/manimals/libs/cloud/") })
        }
    }

    @Test
    fun `the database libraries are downloaded at runtime and not packed into the jar`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            assertThrows(ClassNotFoundException::class.java) { loader.loadClass("com.zaxxer.hikari.HikariDataSource") }
            assertThrows(ClassNotFoundException::class.java) { loader.loadClass("org.sqlite.JDBC") }
            assertThrows(ClassNotFoundException::class.java) { loader.loadClass("org.mariadb.jdbc.Driver") }
        }
        val libraries =
            checkNotNull(javaClass.getResourceAsStream("/manimals-libraries.txt")) {
                "manimals-libraries.txt is not on the classpath"
            }.bufferedReader()
                .use { it.readText() }
        assertTrue("com.zaxxer:HikariCP:" in libraries, libraries)
        assertTrue("org.xerial:sqlite-jdbc:" in libraries, libraries)
        assertTrue("org.mariadb.jdbc:mariadb-java-client:" in libraries, libraries)
        assertTrue("org.postgresql:postgresql:" in libraries, libraries)
        assertTrue("org.jetbrains.exposed:exposed-jdbc:" in libraries, libraries)
    }

    @Test
    fun `the jar does not register JEXL as a script engine of the server`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use {
            assertNull(it.getResource("META-INF/services/javax.script.ScriptEngineFactory"))
        }
    }

    @Test
    fun `the shipped descriptor loads BetterModel first when present and the jar excludes its API`() {
        ZipFile(jar).use { zip ->
            assertTrue(zip.entries().asSequence().none { it.name.startsWith("kr/toxicity/model/") })
            val descriptor =
                zip.getInputStream(zip.getEntry("paper-plugin.yml")).bufferedReader().use {
                    YamlConfiguration.loadConfiguration(it)
                }
            val dependency = checkNotNull(descriptor.getConfigurationSection("dependencies.server.BetterModel"))
            assertEquals("BEFORE", dependency.get("load"))
            assertEquals(false, dependency.get("required"))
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
    fun `the API of WorldGuard is compiled against but not packed into the jar`() {
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            assertThrows(ClassNotFoundException::class.java) {
                loader.loadClass("com.sk89q.worldguard.WorldGuard")
            }
            loader.loadClass("dev.roxandi.manimals.bridge.worldguard.WorldGuardBridge")
        }
        ZipFile(jar).use { zip ->
            val foreign =
                zip
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .filter { it.startsWith("com/sk89q/") }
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
