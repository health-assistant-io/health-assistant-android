package io.healthassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every key in the default `values/` catalogue exists in `values-el/` and the
 * other way round. The lint MissingTranslation gate catches a missing English
 * key, but it does not fail on a stray Greek-only key; this closes that hole and
 * names the offending keys before the lint task runs.
 */
class LocaleParityTest {
    @Test
    fun both_locales_carry_the_same_string_keys() {
        val english = strings("src/main/res/values/strings.xml")
        val greek = strings("src/main/res/values-el/strings.xml")

        assertEquals(
            "values/ and values-el/ must carry the same string keys",
            english.keys,
            greek.keys,
        )
        assertTrue("every English string must be non-empty", english.values.all { it.isNotBlank() })
        assertTrue("every Greek string must be non-empty", greek.values.all { it.isNotBlank() })
    }

    private fun strings(path: String): Map<String, String> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(sourceFile(path))
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length)
            .map { nodes.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent.trim() }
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
