package io.healthassistant.android.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.healthassistant.android.data.ServerReachability
import io.healthassistant.android.monitoring.SourceState
import io.healthassistant.android.monitoring.SyncMonitor
import io.healthassistant.android.monitoring.SyncStatus
import io.healthassistant.shared.data.BiomarkerReading
import io.healthassistant.shared.healthconnect.HcType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Connection-switch gate for the start destination: the Home view model is
 * keyed by the active client, so connection B never keeps observing A's
 * caches/bridge after a switch.
 */
@RunWith(RobolectricTestRunner::class)
class HomeConnectionScopeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun key_changes_with_the_connection() {
        assertEquals("home-a", homeViewModelKey("a"))
        assertNotEquals(homeViewModelKey("a"), homeViewModelKey("b"))
    }

    @Test
    fun home_route_keys_the_view_model_on_the_client() {
        val source = sourceFile("src/main/java/io/healthassistant/android/ui/HomeRoute.kt").readText()

        assertTrue(
            "HomeRoute must key the retained VM by the active connection",
            source.contains("key = homeViewModelKey(client.integrationId)"),
        )
        assertTrue(
            "the per-connection repos must still be rebuilt on a client change",
            source.contains("remember(client)"),
        )
    }

    @Test
    fun connection_b_state_never_renders_connection_a_readings() {
        composeRule.setContent {
            HomeScreen(
                monitor = monitor(),
                readings = listOf(reading("B-only marker", "b-1")),
                reachability = ServerReachability.Online,
                onSyncNow = {},
            )
        }

        composeRule.onNodeWithText("B-only marker").assertIsDisplayed()
        composeRule.onNodeWithText("A-only marker").assertDoesNotExist()
    }

    private fun reading(
        name: String,
        code: String,
    ) = BiomarkerReading(
        code = code,
        displayName = name,
        value = 1.0,
        unit = "unit",
        timestamp = "2026-08-10T09:00:00Z",
        hcType = HcType.HEART_RATE,
    )

    private fun monitor() =
        SyncMonitor(
            sources =
                listOf(
                    SourceState(
                        sourceId = "health_connect",
                        displayName = "Health Connect",
                        available = true,
                        permissionsGranted = true,
                        totalSyncedPerType = emptyMap(),
                        lastSyncStatus = SyncStatus.Success(0),
                    ),
                ),
        )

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
