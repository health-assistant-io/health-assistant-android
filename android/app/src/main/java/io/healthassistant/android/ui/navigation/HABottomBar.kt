package io.healthassistant.android.ui.navigation

import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource

/** Above 130% a five-tab bar cannot fit every label on 360 dp without
 *  breaking a word ("Recor / ds", "Timeli / ne"). The labels are dropped and
 *  the icons keep their content description, so each tab is still named for
 *  TalkBack and stays operable — never a clipped or split label. 1.0 and 1.3
 *  keep the labelled design. */
internal fun bottomBarShowsLabels(fontScale: Float): Boolean = fontScale <= 1.3f

/** The persistent bottom navigation bar. The caller passes the tabs it may
 *  show (the timeline tab is conditional on the server's kill-switch). */
@Composable
fun HABottomBar(
    currentRoute: String?,
    onTabSelected: (HATab) -> Unit,
    tabs: List<HATab> = HATab.entries,
) {
    val showLabels = bottomBarShowsLabels(LocalDensity.current.fontScale)
    NavigationBar {
        tabs.forEach { tab ->
            NavigationBarItem(
                selected = tab.matches(currentRoute),
                onClick = { onTabSelected(tab) },
                icon = { Icon(tab.icon, contentDescription = stringResource(tab.labelRes)) },
                label = if (showLabels) ({ Text(stringResource(tab.labelRes)) }) else null,
            )
        }
    }
}
