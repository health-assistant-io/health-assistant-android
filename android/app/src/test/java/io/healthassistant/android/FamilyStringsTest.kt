package io.healthassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every new family/access string is present and translated in both shipped
 * locales. The key set is compared by prefix, so a string added to one file
 * and forgotten in the other fails here (before the lint MissingTranslation
 * gate) with the exact key names.
 */
class FamilyStringsTest {
    @Test
    fun both_locales_carry_every_family_and_grant_key() {
        val english = familyKeys("src/main/res/values/strings.xml")
        val greek = familyKeys("src/main/res/values-el/strings.xml")

        assertFalse("expected new family strings", english.isEmpty())
        assertEquals("values/ and values-el/ must carry the same family keys", english.keys, greek.keys)
        assertTrue("every English family string must be non-empty", english.values.all { it.isNotBlank() })
        assertTrue("every Greek family string must be non-empty", greek.values.all { it.isNotBlank() })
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
