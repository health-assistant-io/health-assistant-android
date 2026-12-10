package io.healthassistant.android.ui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.healthassistant.android.notifications.NotificationChannels
import io.healthassistant.shared.notifications.RuleSource
import io.healthassistant.shared.notifications.UnifiedNotificationRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** W2.4 — an OS-level channel mute must be visible on the matching in-app row,
 *  not left looking enabled. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationsSettingsSystemMuteTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `a system-muted alert channel is called out on its row`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.deleteNotificationChannel(NotificationChannels.ANOMALY.id)
        mgr.createNotificationChannel(
            NotificationChannel(NotificationChannels.ANOMALY.id, "anomaly", NotificationManager.IMPORTANCE_NONE),
        )

        composeRule.setContent {
            NotificationsSettingsScreen(
                state =
                    NotificationsSettingsUiState(
                        loading = false,
                        rows =
                            listOf(
                                UnifiedNotificationRule(
                                    id = "device:alert:1",
                                    label = "Heart rate alert",
                                    group = "alert",
                                    source = RuleSource.DEVICE,
                                    enabled = true,
                                    mutable = true,
                                ),
                            ),
                    ),
                biomarkerNames = emptyList(),
                onBack = {},
                onRetry = {},
                onToggleRule = {},
                onDeleteTrigger = {},
                onCreateTrigger = { _, _, _, _, _ -> },
                onOpenSystemSettings = {},
                onOpenChannelSettings = {},
            )
        }

        composeRule.onNodeWithText("Muted in system settings").assertIsDisplayed()
    }
}
