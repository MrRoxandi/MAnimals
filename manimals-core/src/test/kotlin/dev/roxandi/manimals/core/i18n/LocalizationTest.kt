package dev.roxandi.manimals.core.i18n

import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.Locale

class LocalizationTest {
    private lateinit var server: ServerMock

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private val languages =
        mapOf(
            "en" to
                mapOf(
                    "command.reload.done" to "content revision {revision} published",
                    "command.only.en" to "English only",
                    "command.usage" to "first\nsecond",
                ),
            "ru" to
                mapOf(
                    "command.reload.done" to "контент ревизии {revision} опубликован",
                    "command.only.ru" to "Только по-русски",
                ),
            "ru_ru" to mapOf("command.only.ru_ru" to "Только для ru_RU"),
        )

    private val russian = Locale.forLanguageTag("ru-RU")

    @Test
    @Tag("R-CFG-14")
    fun `the language of the client wins, then its language, then en`() {
        val lang = Localization(languages)
        assertEquals(
            "контент ревизии 7 опубликован",
            lang.line("command.reload.done", russian, mapOf("revision" to "7")),
        )
        // A full locale file is more precise than the language file.
        assertEquals("Только для ru_RU", lang.line("command.only.ru_ru", russian))
        // ru_RU asks for a key only the language file has.
        assertEquals("Только по-русски", lang.line("command.only.ru", russian))
        // A language without a file falls back to en.
        assertEquals("English only", lang.line("command.only.en", Locale.GERMANY))
        // The console has no client, so it reads en.
        assertEquals("English only", lang.line("command.only.en", server.consoleSender))
    }

    @Test
    @Tag("R-CFG-14")
    fun `a key missing in the language falls back to en and one missing everywhere is shown with a warning`() {
        val warnings = mutableListOf<String>()
        val lang = Localization(languages, warnings::add)
        assertEquals("English only", lang.line("command.only.en", russian))
        val missing = lang.line("command.nothing", russian)
        assertEquals("command.nothing", missing)
        // Once per key, however often it is asked.
        assertEquals("command.nothing", lang.line("command.nothing", russian))
        assertEquals(1, warnings.size, warnings.toString())
        assertTrue("command.nothing" in warnings.single(), warnings.single())
    }

    @Test
    fun `a block is split into lines and values are filled`() {
        val lang = Localization(languages)
        assertEquals(listOf("first", "second"), lang.lines("command.usage", server.consoleSender))
        assertNull(lang.find("command.nothing", server.consoleSender))
        assertNull(lang.find("command.nothing", russian))
    }

    @Test
    fun `the files of the content pipeline give the languages by their id`() {
        val text =
            """
            command:
              a: Текст
              b: {c: deep}
              list: [x]
            """.trimIndent() + "\n"
        val loaded = YamlLoader.load("lang/ru.yml", text)
        assertEquals(emptyList<String>(), loaded.diagnostics.map { it.message })
        val root = loaded.root as MapNode
        val lang = Localization.of(mapOf("lang/ru" to root, "curves" to root))
        assertEquals(setOf("ru"), lang.ids)
        assertEquals(setOf("command.a", "command.b.c"), lang.keys("ru"))
    }

    @Test
    @Tag("R-CFG-14")
    fun `every built-in language has the keys of en`() {
        val builtin = Localization.builtin()
        assertTrue("en" in builtin.ids && "ru" in builtin.ids, builtin.ids.toString())
        val english = builtin.keys("en")
        assertTrue(english.isNotEmpty())
        assertEquals(english, builtin.keys("ru"))
        assertTrue(builtin.line("command.usage", server.consoleSender).isNotEmpty())
    }
}
