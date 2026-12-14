package io.healthassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every family/access string is present and non-blank in **every** shipped
 * locale. The key set is compared by prefix against English, so a string added
 * to `values/` and forgotten elsewhere fails here — with the exact locale and
 * key names — before the lint MissingTranslation gate or the family
 * translations tool ever runs.
 *
 * The set used to be `en` + `el` only; when the app grew to six locales
 * (v1.5.0) this still checked two, so a missing family key in `de` would only
 * surface as an English fallback on a German device.
 */
class FamilyStringsTest {
    private val locales = listOf("values-el", "values-de", "values-fr", "values-es", "values-b+zh+Hans")

    @Test
    fun every_shipped_locale_carries_every_family_and_grant_key() {
        val english = familyKeys("src/main/res/values/strings.xml")
        assertFalse("expected new family strings", english.isEmpty())
        assertTrue("every English family string must be non-empty", english.values.all { it.isNotBlank() })

        locales.forEach { locale ->
            val localized = familyKeys("src/main/res/$locale/strings.xml")
            assertEquals(
                "$locale must carry exactly the English family/grant keys " +
                    "(missing: ${english.keys - localized.keys}, extra: ${localized.keys - english.keys})",
                english.keys,
                localized.keys,
            )
            assertTrue(
                "$locale has a blank family string: " +
                    localized.filterValues { it.isBlank() }.keys,
                localized.values.all { it.isNotBlank() },
            )
        }
    }

    private fun familyKeys(path: String): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(sourceFile(path))
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length)
            .map { nodes.item(it) as Element }
            .filter {
                val name = it.getAttribute("name")
                name.startsWith("family_") || name.startsWith("grant_")
            }.associate { it.getAttribute("name") to it.textContent.trim() }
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
