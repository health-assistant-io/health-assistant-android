package io.healthassistant.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The app-side mirror of core's `i18n.registry.test.ts`: the Kotlin registry,
 * `res/xml/locales_config.xml`, and the actual `res/values-<code>/strings.xml`
 * directories must list the same locales.
 */
class AppLocalesTest {
    @Test
    fun registry_locales_config_and_resource_dirs_agree() {
        val registryTags = AppLocales.shipped.map { it.tag }
        val registryDirs = AppLocales.shipped.map { it.resourceDir }
        assertEquals("registry language tags must be unique", registryTags.size, registryTags.toSet().size)

        assertEquals(
            "AppLocales.kt and locales_config.xml must list the same language tags",
            localeConfigTags(),
            registryTags.toSet(),
        )
        assertEquals(
            "AppLocales.kt and res/values-*/strings.xml must agree",
            localizedValueDirs(),
            registryDirs.filter { it != "values" }.toSet(),
        )
        assertTrue("the default English entry must use values/", "values" in registryDirs)
        assertTrue("res/values/strings.xml must exist", File(resDir(), "values/strings.xml").isFile)

        AppLocales.shipped.forEach { locale ->
            val expectedDir =
                when {
                    locale.tag == "en" -> "values"
                    locale.tag.contains('-') -> "values-b+${locale.tag.replace('-', '+')}"
                    else -> "values-${locale.tag}"
                }
            assertEquals(
                "resource directory for ${locale.tag} must follow the Android qualifier rule",
                expectedDir,
                locale.resourceDir,
            )
        }
    }

    private fun localeConfigTags(): Set<String> {
        val document =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(File(resDir(), "xml/locales_config.xml"))
        val nodes = document.getElementsByTagName("locale")
        return (0 until nodes.length)
            .map { (nodes.item(it) as Element).getAttribute("android:name") }
            .toSet()
    }

    private fun localizedValueDirs(): Set<String> =
        resDir()
            .listFiles()
            .orEmpty()
            .filter {
                it.isDirectory &&
                    it.name.startsWith("values-") &&
                    it.name != "values-night" &&
                    File(it, "strings.xml").isFile
            }.map { it.name }
            .toSet()

    private fun resDir(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "src/main/res")
            if (File(candidate, "values/strings.xml").isFile) return candidate
            dir = dir.parentFile
        }
        error("could not locate src/main/res/values/strings.xml")
    }
}
