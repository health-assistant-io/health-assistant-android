package io.healthassistant.android.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.ui.graphics.vector.ImageVector
import io.healthassistant.android.R
import io.healthassistant.shared.data.SurfaceAvailability

/** The fixed top-level destinations in the bottom NavigationBar: Home, Records,
 *  Family and Profile. Home absorbs the daily check-in sections of the old
 *  Today tab (2026-08-17 merge) and Insights lives under Records as the
 *  Biomarkers page — the graph detail is a drill-down route. Timeline is also
 *  a top-level tab, but only when the server's timeline route is usable;
 *  [visibleTabs] owns that decision. */
enum class HATab(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
) {
    Home("home", R.string.nav_home, Icons.Outlined.Home),
    Records("records", R.string.nav_records, Icons.Outlined.Folder),
    Timeline("timeline", R.string.nav_timeline, Icons.Outlined.History),
    Family("family", R.string.nav_family, Icons.Outlined.People),
    Profile("profile", R.string.nav_profile, Icons.Outlined.Person),
    ;

    /** Matches a nav destination route pattern, tolerating a query-arg suffix. */
    fun matches(route: String?): Boolean = route == this.route || route?.startsWith("${this.route}?") == true
}

/**
 * The tabs the shell may show. A timeline the server turned off (or this
 * credential may not read) is hidden rather than shown as an empty feed; the
 * Records hub carries the explanation. [SurfaceAvailability.UNKNOWN] keeps the
 * tab while the probe is in flight or the device is offline. SIMPLE mode drops
 * the Timeline and Family (management / advanced) tabs.
 */
fun visibleTabs(
    timeline: SurfaceAvailability,
    simpleMode: Boolean = false,
): List<HATab> =
    HATab.entries.filter { tab ->
        when (tab) {
            HATab.Timeline ->
                !simpleMode && timeline != SurfaceAvailability.DISABLED && timeline != SurfaceAvailability.NOT_PERMITTED
            HATab.Family -> !simpleMode
            else -> true
        }
    }

/** Route roots that SIMPLE mode must not reach — the management / advanced
 *  surfaces the shell hides. A deep link (widget, notification, exported
 *  intent) to one of these falls back to Home with a notice instead of being
 *  navigated behind the user's back. */
private val SIMPLE_MODE_BLOCKED_ROOTS: Set<String> =
    setOf(
        HATab.Timeline.route,
        HATab.Family.route,
        HARoutes.DOCUMENTS,
        HARoutes.SEARCH,
        HARoutes.DOCTORS,
        HARoutes.OVERVIEW,
        HARoutes.SYNC,
        HARoutes.SYNC_SETTINGS,
        HARoutes.DATA_STORAGE,
        HARoutes.NOTIFICATIONS_SETTINGS,
        HARoutes.ACCESSIBILITY,
        HARoutes.SUMMARY,
        HARoutes.SHARE_LINKS,
    )

/** A deep-link route resolved against the current disclosure level. [blocked]
 *  is true when SIMPLE mode refused the requested route and [route] is Home. */
data class ResolvedOpenRoute(
    val route: String,
    val blocked: Boolean,
)

/** The destination gate for [OpenRouteRequest]s: SIMPLE mode refuses any route
 *  whose root is an advanced surface, returning Home plus a quiet notice. */
fun resolveOpenRoute(
    route: String,
    simpleMode: Boolean,
): ResolvedOpenRoute {
    if (!simpleMode) return ResolvedOpenRoute(route, blocked = false)
    val root = route.substringBefore('?')
    return if (root in SIMPLE_MODE_BLOCKED_ROOTS) {
        ResolvedOpenRoute(HATab.Home.route, blocked = true)
    } else {
        ResolvedOpenRoute(route, blocked = false)
    }
}

/** Detail routes (full-Scaffold screens reached from a tab; no bottom bar). */
object HARoutes {
    const val SYNC = "sync"
    const val CHAT = "chat"
    const val INBOX = "inbox"
    const val SEARCH = "search"
    const val DATA_QUALITY = "data_quality"
    const val GLUCOSE = "glucose"
    const val SUMMARY = "summary"
    const val SUMMARY_CREATE_ARG = "create"
    const val SUMMARY_WITH_ARG = "summary?create={$SUMMARY_CREATE_ARG}"
    const val SHARE_LINKS = "shared_links"

    fun summary(createLink: Boolean = false): String = if (createLink) "summary?create=true" else SUMMARY

    // Phase H — the native clinical-record list screens (reached from Records).
    const val EXAMINATIONS = "examinations"
    const val DOCUMENTS = "documents"
    const val MEDICATIONS = "medications"
    const val ALLERGIES = "allergies"
    const val VACCINES = "vaccines"
    const val EVENTS = "events"
    const val DOCTORS = "doctors"

    // R6 — server-side notification preferences + triggers.
    const val NOTIFICATIONS_SETTINGS = "notifications_settings"

    // M5 — local alert rules + the plain-language rule builder. The optional
    // code arg prefills the builder (the biomarker detail's "Set an alert").
    const val ALERT_RULES = "alert_rules"
    const val ALERT_RULE_ARG = "code"
    const val ALERT_RULES_WITH_ARG = "alert_rules?code={$ALERT_RULE_ARG}"

    fun alertRules(code: String? = null): String = if (code.isNullOrBlank()) ALERT_RULES else "alert_rules?code=$code"

    // Profile detail pages (hub → page, replacing the expandable cards).
    const val SYNC_SETTINGS = "sync_settings"
    const val DATA_STORAGE = "data_storage"
    const val ACCESSIBILITY = "accessibility"
    const val PRIVACY = "privacy"
    const val ABOUT = "about"
    const val DEVICES = "devices"

    // Biomarkers list (Records › Biomarkers) + its graph detail + the
    // multi-metric wellness overview (M6).
    const val BIOMARKERS = "biomarkers"
    const val BIOMARKER_ARG = "code"
    const val BIOMARKER_DETAIL_WITH_ARG = "biomarker_detail?code={$BIOMARKER_ARG}"
    const val OVERVIEW = "overview"

    fun biomarkerDetail(code: String): String = "biomarker_detail?code=$code"

    const val EXAM_DETAIL_ARG = "examId"
    const val EXAM_DETAIL_WITH_ARG = "exam_detail?examId={$EXAM_DETAIL_ARG}"

    const val DOC_ID_ARG = "docId"
    const val DOC_NAME_ARG = "filename"
    const val DOC_PREVIEW_WITH_ARG =
        "doc_preview?docId={$DOC_ID_ARG}&filename={$DOC_NAME_ARG}"

    const val EVENT_DETAIL_ARG = "eventId"
    const val EVENT_DETAIL_WITH_ARG = "event_detail?eventId={$EVENT_DETAIL_ARG}"

    /** Route into a clinical event's detail (R5). */
    fun eventDetail(eventId: String): String = "event_detail?eventId=$eventId"

    /** Route into an examination's full record. The Phase A flow renders this
     *  natively (ExaminationDetailRoute); a separate "Open in browser" action
     *  still hands the user to the PWA for the rich edit surface. */
    fun examDetail(examId: String): String = "exam_detail?examId=$examId"

    /** Route into the inline image preview (Coil). PDFs / DICOM / others go
     *  through ACTION_VIEW + FileProvider and never reach this route. */
    fun docPreview(
        docId: String,
        filename: String?,
    ): String = "doc_preview?docId=$docId&filename=${filename ?: ""}"
}
