package io.healthassistant.android.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.monitoring.SourceState
import io.healthassistant.android.monitoring.SyncMonitor
import io.healthassistant.android.monitoring.SyncStatus
import io.healthassistant.shared.data.BiomarkerReading
import io.healthassistant.shared.data.HomeViewStyle
import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** R2 gate: the Home dashboard renders metric cards + sync status from a fake
 *  [SyncMonitor] (pure state + lambdas via `setContent`, per the repo's pattern).
 *  Cards are [BiomarkerReading]s — Health Connect types AND instance-only
 *  lab biomarkers render the same way. */
@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun monitor(
        synced: Int = 0,
        dead: Int = 0,
    ): SyncMonitor =
        SyncMonitor(
            sources =
                listOf(
                    SourceState(
                        sourceId = "health_connect",
                        displayName = "Health Connect",
                        available = true,
                        permissionsGranted = true,
                        totalSyncedPerType = if (synced > 0) mapOf(HcType.HEART_RATE to synced) else emptyMap(),
                        lastSyncStatus = SyncStatus.Success(synced),
                    ),
                ),
            outboxDeadLettered = dead,
        )

    private fun heartRateReading() =
        BiomarkerReading(
            code = HcType.HEART_RATE.code,
            displayName = "Heart Rate",
            value = 72.0,
            unit = "bpm",
            timestamp = "2026-08-10T09:00:00Z",
            hcType = HcType.HEART_RATE,
        )

    private fun glucoseReading() =
        BiomarkerReading(
            code = "2345-7",
            displayName = "Fasting Glucose",
            value = 5.5,
            unit = "mmol/L",
            timestamp = "2026-08-10T08:00:00Z",
        )

    private fun oxygenSaturationReading() =
        BiomarkerReading(
            code = "59408-5",
            displayName = "Oxygen Saturation",
            value = 97.0,
            unit = "%",
            timestamp = "2026-08-10T09:00:00Z",
        )

    @Test
    fun metric_card_shows_reading_value_and_unit() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(heartRateReading()),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Heart Rate").assertIsDisplayed()
        composeRule.onNodeWithText("72").assertIsDisplayed()
        composeRule.onNodeWithText("bpm").assertIsDisplayed()
    }

    @Test
    fun header_shows_brand_icon_and_app_name() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        // Brand header: app name + icon (content description = app name).
        composeRule.onNodeWithContentDescription("Health Assistant").assertIsDisplayed()
        composeRule.onNodeWithText("Health Assistant").assertIsDisplayed()
    }

    @Test
    fun instance_only_biomarker_renders_alongside_hc_card() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(heartRateReading(), glucoseReading()),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Heart Rate").assertIsDisplayed()
        composeRule.onNodeWithText("Fasting Glucose").assertIsDisplayed()
        composeRule.onNodeWithText("5.5").assertIsDisplayed()
    }

    @Test
    fun placeholder_shown_when_no_readings() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("No readings yet — sync to see your health data.").assertIsDisplayed()
    }

    /** The reported capture: the chip said "Up to date" (a successful read had
     *  completed) while the body promised that a sync would produce readings.
     *  A synced-but-empty record must say what it needs instead. */
    @Test
    fun up_to_date_with_an_empty_record_never_promises_a_sync() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                staleMeta =
                    io.healthassistant.shared.data.cache.CacheMetaState(
                        domain = io.healthassistant.shared.data.cache.CacheDomain.OBSERVATIONS,
                        lastSuccessAtEpochMs = System.currentTimeMillis() - 60_000L,
                        lastError = null,
                        rowCount = 0,
                    ),
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Up to date").assertIsDisplayed()
        composeRule.onNodeWithText("No readings yet. Connect a device or add one manually.").assertIsDisplayed()
        composeRule.onNodeWithText("No readings yet — sync to see your health data.").assertDoesNotExist()
    }

    @Test
    fun never_synced_empty_record_may_still_invite_a_sync() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Never synced").assertIsDisplayed()
        composeRule.onNodeWithText("No readings yet — sync to see your health data.").assertIsDisplayed()
        composeRule.onNodeWithText("No readings yet. Connect a device or add one manually.").assertDoesNotExist()
    }

    @Test
    fun offline_banner_shown_when_offline() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.NoInternet,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("You're offline — showing last saved data").assertIsDisplayed()
    }

    @Test
    fun status_menu_prefers_the_cache_last_updated_label() {
        // M9 pull-to-refresh polish: "Updated X ago" comes from the
        // observations cache meta (the StaleChip source), not the push-sync
        // monitor, so it advances on every pull refresh. Since the v1.3
        // header rework it lives in the status dropdown's header block.
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                staleMeta =
                    io.healthassistant.shared.data.cache.CacheMetaState(
                        domain = io.healthassistant.shared.data.cache.CacheDomain.OBSERVATIONS,
                        lastSuccessAtEpochMs = System.currentTimeMillis() - 2 * 60_000L,
                        lastError = null,
                        rowCount = 12,
                    ),
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithContentDescription("Status and dashboard options").performClick()
        composeRule.onNodeWithText("Updated 2 min ago").assertIsDisplayed()
    }

    @Test
    fun dead_lettered_items_surface_error_status() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(dead = 2),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                onSyncNow = {},
                onOpenSync = {},
            )
        }

        composeRule.onNodeWithText("Some readings couldn't sync").assertIsDisplayed()
    }

    @Test
    fun renders_without_layout_break_at_font_scale_2x() {
        // R8 a11y gate: the whole Home layout must not break at the OS "largest"
        // font scale. Simulated with a 2.0× fontScale (density 2x = hdpi baseline).
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 2f)) {
                HomeScreen(
                    monitor = monitor(synced = 3),
                    readings = listOf(heartRateReading(), glucoseReading()),
                    reachability = ServerReachability.Online,
                    onSyncNow = {},
                )
            }
        }

        composeRule.onNodeWithText("Heart Rate").assertIsDisplayed()
        composeRule.onNodeWithText("Fasting Glucose").assertIsDisplayed()
    }

    /** The reported 130% capture: the header squeezed the wordmark into
     *  "Health / Assista / nt". At a large font scale the status chip moves
     *  below the wordmark and the wordmark keeps whole words. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun header_keeps_whole_words_at_130_percent_on_360dp() {
        setHomeAtFontScale(1.3f)
        assertWordmarkIsWhole()
        assertStatusChipSitsBelowTheWordmark()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun header_keeps_whole_words_at_200_percent_on_360dp() {
        setHomeAtFontScale(2.0f)
        assertWordmarkIsWhole()
        assertStatusChipSitsBelowTheWordmark()
    }

    /** The phone the defect was captured on (411 dp wide). */
    @Test
    fun header_keeps_whole_words_at_130_percent_on_the_captured_device() {
        setHomeAtFontScale(1.3f)
        assertWordmarkIsWhole()
        assertStatusChipSitsBelowTheWordmark()
    }

    private fun setHomeAtFontScale(fontScale: Float) {
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = base.density, fontScale = fontScale)) {
                HomeScreen(
                    monitor = monitor(synced = 3),
                    readings = listOf(heartRateReading(), glucoseReading()),
                    reachability = ServerReachability.Online,
                    onSyncNow = {},
                    onOpenAssistant = {},
                )
            }
        }
    }

    /** Reconstructs the wordmark from the rendered line breaks: a mid-word
     *  split ("Assista" + "nt") can never rejoin to the title. */
    private fun assertWordmarkIsWhole() {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText("Health Assistant", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val text = layout.layoutInput.text.text
        val lines = (0 until layout.lineCount).map { line -> text.substring(layout.getLineStart(line), layout.getLineEnd(line)) }
        assertEquals("Health Assistant", lines.map { it.trim() }.joinToString(" "))
        assertTrue("the wordmark must fit one or two lines, got ${lines.size}", lines.size <= 2)
    }

    private fun assertStatusChipSitsBelowTheWordmark() {
        val title =
            composeRule
                .onNodeWithText("Health Assistant", useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot
        val chip =
            composeRule
                .onNodeWithContentDescription("Status and dashboard options")
                .fetchSemanticsNode()
                .boundsInRoot
        assertTrue(
            "the status chip ($chip) must sit below the wordmark ($title) so the title keeps the width",
            chip.top >= title.bottom,
        )
    }

    /** The reported 200% capture: a half-width GRID card split "Oxygen
     *  Saturation" into "Oxygen Saturatio" / "n". Above 130% the grid
     *  collapses to one full-width column, so the title wraps at the space. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun metric_card_title_is_never_split_inside_a_word_at_200_percent() {
        setHomeWithOxygenAtFontScale(2.0f)
        val lines = metricTitleLines()
        assertEquals("Oxygen Saturation", lines.joinToString(" "))
        assertTrue("the title must fit one or two whole-word lines, got $lines", lines.size <= 2)
    }

    /** Snapshot of the 1.0 line structure: the two-column GRID is unchanged,
     *  so "Oxygen" / "Saturation" stay on two whole-word lines. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun metric_card_line_structure_at_normal_scale_is_unchanged() {
        setHomeWithOxygenAtFontScale(1.0f)
        assertEquals(listOf("Oxygen", "Saturation"), metricTitleLines())
    }

    /** Snapshot of the 1.3 line structure — identical to 1.0. Only above
     *  130% does the grid collapse. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun metric_card_line_structure_at_130_percent_is_unchanged() {
        setHomeWithOxygenAtFontScale(1.3f)
        assertEquals(listOf("Oxygen", "Saturation"), metricTitleLines())
    }

    @Test
    fun metric_grid_keeps_two_columns_through_130_and_collapses_at_200() {
        assertEquals(2, metricGridColumns(1.0f))
        assertEquals(2, metricGridColumns(1.3f))
        assertEquals(1, metricGridColumns(2.0f))
    }

    private fun setHomeWithOxygenAtFontScale(fontScale: Float) {
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = base.density, fontScale = fontScale)) {
                HomeScreen(
                    monitor = monitor(synced = 3),
                    readings = listOf(oxygenSaturationReading(), heartRateReading()),
                    reachability = ServerReachability.Online,
                    onSyncNow = {},
                )
            }
        }
    }

    /** Reconstructs the rendered title lines from the text layout, so a
     *  mid-word split cannot be mistaken for a whole word. */
    private fun metricTitleLines(): List<String> {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText("Oxygen Saturation", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val text = layout.layoutInput.text.text
        return (0 until layout.lineCount).map { line ->
            text.substring(layout.getLineStart(line), layout.getLineEnd(line)).trim()
        }
    }

    @Test
    fun simple_view_style_renders_large_single_column_cards() {
        // Simple view: the large, single-column grid still shows every card.
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(heartRateReading(), glucoseReading()),
                reachability = ServerReachability.Online,
                viewStyle = HomeViewStyle.SIMPLE,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Heart Rate").assertIsDisplayed()
        composeRule.onNodeWithText("Fasting Glucose").assertIsDisplayed()
        composeRule.onNodeWithText("72").assertIsDisplayed()
    }

    @Test
    fun status_menu_layout_section_reports_change() {
        var chosen: HomeViewStyle? = null
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(heartRateReading()),
                reachability = ServerReachability.Online,
                viewStyle = HomeViewStyle.GRID,
                onCycleViewStyle = { chosen = it },
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithContentDescription("Status and dashboard options").performClick()
        composeRule.onNodeWithText("Layout").assertExists()
        composeRule.onNodeWithText("List").performClick()

        assertEquals(HomeViewStyle.LIST, chosen)
    }

    @Test
    fun status_menu_edit_item_opens_dashboard_editor() {
        var editOpen = false
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(heartRateReading()),
                reachability = ServerReachability.Online,
                onOpenEdit = { editOpen = true },
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithContentDescription("Status and dashboard options").performClick()
        composeRule.onNodeWithText("Edit dashboard").performClick()

        assertEquals(true, editOpen)
    }

    @Test
    fun ai_button_renders_and_fires_hand_off() {
        var opened = false
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                onSyncNow = {},
                onOpenAssistant = { opened = true },
            )
        }

        composeRule.onNodeWithContentDescription("Ask the assistant").performClick()

        assertEquals(true, opened)
    }

    @Test
    fun assistant_card_hidden_without_callback() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Ask the assistant").assertDoesNotExist()
    }

    @Test
    fun checkin_sections_render_and_rows_fire_intents() {
        var examOpened: String? = null
        var inboxOpened = false
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(heartRateReading()),
                reachability = ServerReachability.Online,
                medications =
                    listOf(
                        io.healthassistant.bridge.Medication(
                            id = "m1",
                            status = "ACTIVE",
                            dosage = "10 mg daily",
                        ),
                    ),
                recentExams =
                    listOf(
                        io.healthassistant.shared.data.ExaminationSummary(
                            id = "e1",
                            examinationDate = "2026-08-01",
                            notes = "<p>Lipid panel</p>",
                            extractionStatus = "completed",
                        ),
                    ),
                inbox =
                    listOf(
                        io.healthassistant.bridge.NotificationItem(
                            recipientId = "r1",
                            status = "unread",
                            notification =
                                io.healthassistant.bridge.NotificationEnvelope(
                                    id = "n1",
                                    title = "Glucose out of range",
                                    body = "Reading exceeds the upper reference.",
                                ),
                        ),
                    ),
                unreadCount = 2,
                onSyncNow = {},
                onOpenExam = { examOpened = it },
                onOpenInbox = { inboxOpened = true },
            )
        }

        composeRule.onNodeWithText("Medications").assertIsDisplayed()
        composeRule.onNodeWithText("10 mg daily").assertIsDisplayed()
        composeRule.onNodeWithText("Recent results").assertIsDisplayed()
        composeRule.onNodeWithText("Lipid panel · Ready").assertIsDisplayed()
        composeRule.onNodeWithText("Glucose out of range").assertIsDisplayed()
        composeRule.onNodeWithText("2").assertIsDisplayed()

        composeRule.onNodeWithText("2026-08-01").performClick()
        org.junit.Assert.assertEquals("e1", examOpened)
        composeRule.onNodeWithText("Inbox").performClick()
        org.junit.Assert.assertTrue(inboxOpened)
    }

    @Test
    fun rate_limited_renders_retrying_and_never_the_empty_claim() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                rateLimited = true,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Your server asked us to slow down — retrying shortly.").assertIsDisplayed()
        composeRule.onNodeWithText("No readings yet — sync to see your health data.").assertDoesNotExist()
    }

    @Test
    fun loading_renders_a_skeleton_instead_of_the_empty_claim() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                loading = true,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("No readings yet — sync to see your health data.").assertDoesNotExist()
        composeRule.onNodeWithTag("list_skeleton").assertExists()
    }

    @Test
    fun loading_status_never_claims_up_to_date() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                loading = true,
                staleMeta =
                    io.healthassistant.shared.data.cache.CacheMetaState(
                        domain = io.healthassistant.shared.data.cache.CacheDomain.OBSERVATIONS,
                        lastSuccessAtEpochMs = System.currentTimeMillis() - 60_000L,
                        lastError = null,
                        rowCount = 3,
                    ),
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
        composeRule.onNodeWithText("Up to date").assertDoesNotExist()
    }

    @Test
    fun never_synced_status_without_a_known_sync() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = emptyList(),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Never synced").assertIsDisplayed()
        composeRule.onNodeWithText("Up to date").assertDoesNotExist()
    }

    @Test
    fun cached_content_still_renders_while_offline() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(heartRateReading()),
                reachability = ServerReachability.NoInternet,
                staleMeta =
                    io.healthassistant.shared.data.cache.CacheMetaState(
                        domain = io.healthassistant.shared.data.cache.CacheDomain.OBSERVATIONS,
                        lastSuccessAtEpochMs = System.currentTimeMillis() - 120_000L,
                        lastError = "offline",
                        rowCount = 1,
                    ),
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("Heart Rate").assertIsDisplayed()
        composeRule.onNodeWithText("72").assertIsDisplayed()
    }
}
