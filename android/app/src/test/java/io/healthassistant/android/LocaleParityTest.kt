package io.healthassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Locale parity for the shipped `en` / `el` catalogues: the same `<string>`
 * keys, the same `<plurals>` keys and quantities, and the same format
 * placeholders per key. Lint's `MissingTranslation` catches a missing English
 * key but not a stray Greek-only key or a `%1$s` vs `%1$d` mismatch; this does.
 */
class LocaleParityTest {
    private val placeholder = Regex("%(?:\\d+\\$)?[sd]")

    @Test
    fun both_locales_carry_the_same_strings_and_plurals() {
        val english = strings("src/main/res/values/strings.xml")
        val greek = strings("src/main/res/values-el/strings.xml")

        assertEquals("values/ and values-el/ must carry the same string keys", english.keys, greek.keys)
        assertTrue("every English string must be non-empty", english.values.all { it.isNotBlank() })
        assertTrue("every Greek string must be non-empty", greek.values.all { it.isNotBlank() })

        english.forEach { (key, value) ->
            assertEquals("placeholder mismatch for $key", placeholders(value), placeholders(greek.getValue(key)))
        }

        val englishPlurals = plurals("src/main/res/values/strings.xml")
        val greekPlurals = plurals("src/main/res/values-el/strings.xml")
        assertEquals("values/ and values-el/ must carry the same plural keys", englishPlurals.keys, greekPlurals.keys)
        englishPlurals.forEach { (key, quantities) ->
            val greekQuantities = greekPlurals.getValue(key)
            assertEquals("plural quantities mismatch for $key", quantities.keys, greekQuantities.keys)
            quantities.forEach { (quantity, value) ->
                assertTrue("empty $key/$quantity", value.isNotBlank())
                assertTrue("empty Greek $key/$quantity", greekQuantities.getValue(quantity).isNotBlank())
                assertEquals(
                    "placeholder mismatch for plural $key/$quantity",
                    placeholders(value),
                    placeholders(greekQuantities.getValue(quantity)),
                )
            }
        }
    }

    private fun placeholders(text: String): List<String> =
        placeholder
            .findAll(text)
            .map { it.value }
            .sorted()
            .toList()

    private fun strings(path: String): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(sourceFile(path))
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length)
            .map { nodes.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent.trim() }
    }

    private fun plurals(path: String): Map<String, Map<String, String>> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(sourceFile(path))
        val nodes = document.getElementsByTagName("plurals")
        return (0 until nodes.length).associate { index ->
            val pluralsElement = nodes.item(index) as Element
            val items = pluralsElement.getElementsByTagName("item")
            val quantities =
                (0 until items.length).associate { itemIndex ->
                    val item = items.item(itemIndex) as Element
                    item.getAttribute("quantity") to item.textContent.trim()
                }
            pluralsElement.getAttribute("name") to quantities
        }
    }

    private fun sourceFile(path: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, path)
            if (candidate.exists()) return candidate
            dir = dir.parentFile
        }
        return File(path)
    }
}
