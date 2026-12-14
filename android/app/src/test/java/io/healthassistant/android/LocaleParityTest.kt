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
            "language_german" to "language endonym",
            "language_french" to "language endonym",
            "language_spanish" to "language endonym",
            "language_chinese" to "language endonym",
            "about_creator_name" to "proper name",
            "about_website" to "loanword in German",
            "alerts_value_pending" to "typographic ellipsis",
        )

    // Cognates that a specific locale legitimately shares with English
    // (French "Documents", German "Status"). Kept per locale so a later locale
    // cannot inherit an exemption it does not deserve: Spanish must still
    // translate "Documents" -> "Documentos".
    private val allowedCognates: Map<String, Map<String, String>> =
        mapOf(
            "de" to
                mapOf(
                    "alerts_value_pending" to "typographic ellipsis",
                    "allergies_name_label" to "German cognate (Allergen)",
                    "detail_status" to "German loanword (Status)",
                    "documents_download" to "German loanword (Download)",
                    "documents_filter_status" to "German loanword (Status)",
                    "doctors_name_label" to "German (Name)",
                    "family_access_status" to "German loanword (Status)",
                    "family_name_label" to "German (Name)",
                    "home_layout_section" to "German loanword (Layout)",
                    "home_offline_short" to "German loanword (Offline)",
                    "insights_biomarker" to "German loanword (Biomarker)",
                    "medications_name_label" to "German (Name)",
                    "notif_source_server" to "German loanword (Server)",
                    "profile_about_version" to "German loanword (Version)",
                    "profile_server" to "German loanword (Server)",
                    "search_group_patient" to "German loanword (Patient)",
                    "share_code_a11y" to "German loanword (Code)",
                    "share_field_code" to "German loanword (Code)",
                    "share_field_link" to "German loanword (Link)",
                    "status_normal" to "German loanword (Normal)",
                    "timeline_source_observation" to "German loanword (Biomarker)",
                    "triggers_biomarker" to "German loanword (Biomarker)",
                ),
            "es" to
                mapOf(
                    "notif_channel_general" to "Spanish cognate (General)",
                    "status_normal" to "Spanish cognate (Normal)",
                ),
            "fr" to
                mapOf(
                    "alerts_window_15m" to "French cognate (15 minutes)",
                    "alerts_window_30m" to "French cognate (30 minutes)",
                    "alerts_window_5m" to "French cognate (5 minutes)",
                    "allergies_title" to "French cognate (Allergies)",
                    "biomarkers_trend_flat" to "French cognate (Stable)",
                    "chat_history" to "French cognate (Conversations)",
                    "chat_sessions_title" to "French cognate (Conversations)",
                    "chat_title" to "French cognate (Assistant)",
                    "data_domain_allergies" to "French cognate (Allergies)",
                    "data_domain_documents" to "French cognate (Documents)",
                    "data_domain_notifications" to "French cognate (Notifications)",
                    "data_domain_observations" to "French cognate (Observations)",
                    "detail_dose" to "French cognate (Dose)",
                    "documents_filter_date" to "French cognate (Date)",
                    "documents_filter_type" to "French cognate (Type)",
                    "documents_type_image" to "French cognate (Image)",
                    "events_notes" to "French cognate (Notes)",
                    "events_occurrences" to "French cognate (Occurrences)",
                    "exam_field_date" to "French cognate (Date)",
                    "exam_field_notes" to "French cognate (Notes)",
                    "home_notification_fallback" to "French cognate (Notification)",
                    "notification_fallback" to "French cognate (Notification)",
                    "notifications_settings_title" to "French cognate (Notifications)",
                    "profile_about_version" to "French loanword (Version)",
                    "profile_notifications_section" to "French cognate (Notifications)",
                    "records_allergies" to "French cognate (Allergies)",
                    "records_document" to "French cognate (Document)",
                    "records_documents_section" to "French cognate (Documents)",
                    "search_group_allergies" to "French cognate (Allergies)",
                    "search_group_documents" to "French cognate (Documents)",
                    "search_group_patient" to "French cognate (Patient)",
                    "settings_group_cycle" to "French cognate (Cycle)",
                    "share_field_code" to "French cognate (Code)",
                    "status_normal" to "French cognate (Normal)",
                    "summary_section_allergies" to "French cognate (Allergies)",
                    "summary_sheet_source" to "French cognate (Source)",
                    "sync_diagnostics" to "French cognate (Diagnostics)",
                    "timeline_source_document" to "French cognate (Document)",
                    "timeline_source_dose" to "French cognate (Dose)",
                    "triggers_operator" to "French cognate (Condition)",
                ),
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
        assertTrue(
            "every allowedCognates entry must state why it is allowed",
            allowedCognates.values.all { map -> map.values.all { it.isNotBlank() } },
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
        val tag = localeTag(dirName)
        val reason =
            allowedUntranslated[allowlistKey]
                ?: allowedCognates[tag]?.get(allowlistKey)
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
