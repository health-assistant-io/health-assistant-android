package io.healthassistant.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Locale parity for every shipped `values-*` catalogue that carries a
 * `strings.xml`: the same `<string>` and `<plurals>` keys as English
 * (`values/`), non-blank values, identical placeholder multisets, the CLDR
 * plural categories the target locale can select, and no untranslated English
 * copy beyond the explicit allowlist below.
 */
class LocaleParityTest {
    private val placeholder = Regex("%(?:\\d+\\$)?[sd]")

    // CLDR plural categories each shipped locale can select
    // (https://cldr.unicode.org/index/cldr-spec/plural-rules, CLDR 46).
    // `es`/`fr` add `many`; `zh-Hans` selects only `other`.
    private val requiredPluralCategories =
        mapOf(
            "en" to setOf("one", "other"),
            "el" to setOf("one", "other"),
            "de" to setOf("one", "other"),
            "es" to setOf("one", "many", "other"),
            "fr" to setOf("one", "many", "other"),
            "zh-Hans" to setOf("other"),
        )

    // Values that are intentionally byte-identical to English in every locale.
    // The reason says why the copy is allowed, so a translator can tell an
    // intentional brand/format string from a missed translation.
    private val allowedUntranslated =
        mapOf(
            "action_ok" to "universal abbreviation / loanword",
            "alerts_value_pending" to "typographic ellipsis",
            "app_name" to "brand name",
            "about_copyright" to "copyright / company name",
            "about_github" to "brand name",
            "about_tagline" to "product tagline kept in English",
            "dashboard_title" to "brand name",
            "doctors_email_label" to "loanword used in Greek UI",
            "documents_type_pdf" to "file-format acronym",
            "events_intensity_placeholder" to "numeric range format example",
            "exams_upload_default_name" to "synthetic filename format example",
            "language_english" to "language endonym",
            "language_greek" to "language endonym",
            "medications_schedule_times_hint" to "time format example",
            "onboarding_connection_code_placeholder" to "URL/credential format example",
            "overview_scale_z_score" to "statistical term",
            "profile_about_docs_url" to "URL",
            "settings_health_connect" to "Android platform brand name",
            "settings_none_dash" to "typographic dash",
            "theme_aurora" to "theme proper name",
            "theme_material_you" to "Google Material brand name",
        )

    @Test
    fun every_locale_carries_the_same_keys_placeholders_and_plural_categories() {
        val english = strings("values")
        val englishPlurals = plurals("values")
        assertTrue("every English string must be non-empty", english.values.all { it.isNotBlank() })
        assertTrue(
            "every English plural item must be non-empty",
            englishPlurals.values.all { items -> items.values.all { it.isNotBlank() } },
        )

        val localeDirs = localizedResourceDirs()
        assertTrue("expected at least one localized values-*/strings.xml", localeDirs.isNotEmpty())

        localeDirs.forEach { dirName ->
            val tag = localeTag(dirName)
            val requiredCategories =
                requiredPluralCategories[tag]
                    ?: error("no CLDR plural category table entry for $tag ($dirName)")
            val target = strings(dirName)
            val targetPlurals = plurals(dirName)

            assertEquals("$dirName and values/ must carry the same string keys", english.keys, target.keys)
            assertTrue("every $tag string must be non-empty", target.values.all { it.isNotBlank() })

            english.forEach { (key, value) ->
                assertEquals(
                    "placeholder mismatch for $key in $dirName",
                    placeholders(value),
                    placeholders(target.getValue(key)),
                )
            }

            assertEquals(
                "$dirName and values/ must carry the same plural keys",
                englishPlurals.keys,
                targetPlurals.keys,
            )
            englishPlurals.forEach { (key, englishQuantities) ->
                val targetQuantities = targetPlurals.getValue(key)
                val missing = requiredCategories - targetQuantities.keys
                assertTrue(
                    "plural $key in $dirName is missing CLDR categories $missing " +
                        "(required for $tag: $requiredCategories; found ${targetQuantities.keys})",
                    missing.isEmpty(),
                )
                targetQuantities.forEach { (quantity, targetValue) ->
                    assertTrue("empty $key/$quantity in $dirName", targetValue.isNotBlank())
                    val expectedValue =
                        englishQuantities[quantity]
                            ?: englishQuantities["other"]
                            ?: error("English plural $key has no other item")
                    assertEquals(
                        "placeholder mismatch for plural $key/$quantity in $dirName",
                        placeholders(expectedValue),
                        placeholders(targetValue),
                    )
                }
            }
        }
    }

    @Test
    fun no_locale_ships_untranslated_english_copy_beyond_the_allowlist() {
        val english = strings("values")
        val englishPlurals = plurals("values")
        val localeDirs = localizedResourceDirs()
        assertTrue("expected at least one localized values-*/strings.xml", localeDirs.isNotEmpty())
        assertTrue(
            "every allowedUntranslated entry must state why it is allowed",
            allowedUntranslated.values.all { it.isNotBlank() },
        )

        localeDirs.forEach { dirName ->
            val target = strings(dirName)
            val targetPlurals = plurals(dirName)

            english.forEach { (key, value) ->
                assertTranslatedOrAllowed(dirName, key, value, target.getValue(key))
            }
            englishPlurals.forEach { (key, quantities) ->
                val targetQuantities = targetPlurals.getValue(key)
                targetQuantities.forEach { (quantity, targetValue) ->
                    val englishValue = quantities[quantity] ?: quantities["other"] ?: return@forEach
                    assertTranslatedOrAllowed(dirName, "plural $key/$quantity", englishValue, targetValue)
                }
            }
        }
    }

    private fun assertTranslatedOrAllowed(
        dirName: String,
        key: String,
        englishValue: String,
        targetValue: String,
    ) {
        if (targetValue != englishValue) return
        val allowlistKey = key.removePrefix("plural ").substringBefore('/')
        val reason = allowedUntranslated[allowlistKey]
        assertTrue(
            "$dirName/$key is byte-identical to the English value \"$englishValue\" " +
                "(untranslated copy). Translate it, or add \"$allowlistKey\" to allowedUntranslated " +
                "with why it is allowed. Allowlisted keys and reasons: " +
                allowedUntranslated.entries.joinToString { "\"${it.key}\" — ${it.value}" },
            reason != null && reason.isNotBlank(),
        )
    }

    private fun placeholders(text: String): List<String> =
        placeholder
            .findAll(text)
            .map { it.value }
            .sorted()
            .toList()

    private fun localizedResourceDirs(): List<String> =
        resDir()
            .listFiles()
            .orEmpty()
            .filter {
                it.isDirectory &&
                    it.name.startsWith("values-") &&
                    it.name != "values-night" &&
                    File(it, "strings.xml").isFile
            }.map { it.name }
            .sorted()

    private fun localeTag(dirName: String): String {
        val qualifier = dirName.removePrefix("values-")
        return if (qualifier.startsWith("b+")) {
            qualifier.removePrefix("b+").replace('+', '-')
        } else {
            qualifier
        }
    }

    private fun strings(dirName: String): Map<String, String> {
        val document = parse("$RES_DIR/$dirName/strings.xml")
        val nodes = document.getElementsByTagName("string")
        return (0 until nodes.length)
            .map { nodes.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent.trim() }
    }

    private fun plurals(dirName: String): Map<String, Map<String, String>> {
        val document = parse("$RES_DIR/$dirName/strings.xml")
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

    private fun parse(path: String): org.w3c.dom.Document =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(sourceFile(path))

    private fun resDir(): File = requireNotNull(sourceFile("$RES_DIR/values/strings.xml").parentFile?.parentFile)

    private fun sourceFile(path: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, path)
            if (candidate.exists()) return candidate
            dir = dir.parentFile
        }
        return File(path)
    }

    private companion object {
        const val RES_DIR = "src/main/res"
    }
}
