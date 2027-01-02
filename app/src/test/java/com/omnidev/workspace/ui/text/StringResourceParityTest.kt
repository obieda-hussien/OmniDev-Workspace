package com.omnidev.workspace.ui.text

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every user-facing string exists in both languages, with the same format arguments.
 *
 * A key added only to `values/` leaves an Arabic build showing English, and a key whose Arabic copy
 * drops a `%1$s` either throws at format time or silently loses the value the sentence is about.
 * Neither is visible until someone runs the app in Arabic, which is why it is checked here instead.
 *
 * This asserts structure only. It does not judge the wording of a translation, because that is a
 * decision for the person reading it, not for a regex.
 */
class StringResourceParityTest {

    private val translated = listOf("strings_runtime_copy.xml", "strings_run_status.xml", "strings_system_descriptions.xml")

    @Test
    fun everyStringHasAnArabicCopy() {
        for (name in translated) {
            val english = strings("values/$name")
            val arabic = strings("values-ar/$name")
            assertTrue("$name defines no strings", english.isNotEmpty())
            assertEquals("$name: the two languages do not define the same keys", english.keys, arabic.keys)
        }
    }

    @Test
    fun everyArabicCopyUsesTheSameArguments() {
        for (name in translated) {
            val english = strings("values/$name")
            val arabic = strings("values-ar/$name")
            for (key in english.keys) {
                assertEquals(
                    "$name: '$key' takes different format arguments in Arabic",
                    arguments(english.getValue(key)),
                    arguments(arabic.getValue(key))
                )
            }
        }
    }

    @Test
    fun noStringIsDefinedTwiceInOneFile() {
        for (name in translated) {
            val text = resource("values/$name").readText()
            val keys = STRING.findAll(text).map { it.groupValues[1] }.toList()
            assertEquals("$name defines a key twice", keys.distinct().size, keys.size)
        }
    }

    private fun strings(path: String): Map<String, String> =
        STRING.findAll(resource(path).readText()).associate { it.groupValues[1] to it.groupValues[2] }

    private fun arguments(value: String): List<String> =
        ARGUMENT.findAll(value).map { it.value }.sorted().toList()

    private fun resource(path: String): File =
        listOf(File("src/main/res/$path"), File("app/src/main/res/$path"))
            .firstOrNull { it.isFile }
            ?: error("cannot find res/$path from ${File(".").absolutePath}")

    private companion object {
        val STRING = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        val ARGUMENT = Regex("""%\d+\$[sd]|%[sd]""")
    }
}
