package io.healthassistant.android.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.healthassistant.android.R
import io.healthassistant.android.settings.UiMode
import io.healthassistant.android.settings.UiTheme
import io.healthassistant.android.ui.theme.AuroraDarkColors
import io.healthassistant.android.ui.theme.AuroraLightColors
import io.healthassistant.android.ui.theme.HADarkColors
import io.healthassistant.android.ui.theme.HALightColors

/**
 * Profile tab — the settings hub. Each concern lives on its own detail page
 * (hub → page, replacing the old expandable cards which nested scrolling and
 * crashed on expand); this screen shows the connection card, the Simple /
 * Advanced mode pick (K-simple-mode), and one tappable row per destination.
 * Rows with a null callback are hidden (K.3: SIMPLE keeps connection, mode,
 * app-lock and About; the advanced surfaces — web dashboard, sync, server
 * notifications, device notifications, accessibility — drop out). Pure state
 * + lambdas; the owning [ProfileRoute] wires navigation.
 */
@Composable
fun ProfileScreen(
    connectionLabel: String?,
    connectionId: String?,
    onSwitchConnection: (() -> Unit)?,
    onOpenWebApp: (() -> Unit)? = null,
    onOpenSync: (() -> Unit)?,
    onOpenSyncSettings: (() -> Unit)?,
    onOpenDataStorage: (() -> Unit)?,
    onOpenAlerts: (() -> Unit)? = null,
    onOpenServerNotifications: (() -> Unit)?,
    onOpenDevices: (() -> Unit)? = null,
    onOpenAccessibility: (() -> Unit)?,
    onOpenPrivacy: () -> Unit,
    onOpenAbout: () -> Unit,
    onDisconnect: (() -> Unit)?,
    mode: UiMode = UiMode.ADVANCED,
    onSetMode: (UiMode) -> Unit = {},
    theme: UiTheme = UiTheme.AURORA,
    onSetTheme: (UiTheme) -> Unit = {},
    cleartextConnection: Boolean = false,
    cleartextAllowed: Boolean = true,
    onRequireHttps: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.Person,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.size(12.dp))
            Text(stringResource(R.string.profile_title), style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(4.dp))

        ConnectionSection(
            connectionLabel = connectionLabel,
            connectionId = connectionId,
            onSwitchConnection = onSwitchConnection,
            onDisconnect = onDisconnect,
        )
        if (cleartextConnection) {
            Spacer(Modifier.height(12.dp))
            CleartextWarning(allowed = cleartextAllowed, onRequireHttps = onRequireHttps)
        }
        Spacer(Modifier.height(16.dp))
        SettingsSection {
            ModeRowWithMenu(mode = mode, onSelect = onSetMode)
            HorizontalDivider(Modifier.padding(start = 40.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ThemeRowWithMenu(theme = theme, onSelect = onSetTheme)
            HorizontalDivider(Modifier.padding(start = 40.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LanguageRowWithMenu()
        }
        onOpenWebApp?.let {
            Spacer(Modifier.height(16.dp))
            SettingsRow(
                icon = Icons.Outlined.Language,
                title = stringResource(R.string.profile_open_web),
                subtitle = stringResource(R.string.profile_open_web_subtitle),
                onClick = it,
                showDivider = false,
            )
        }
        Spacer(Modifier.height(16.dp))

        SettingsSection {
            onOpenDevices?.let {
                SettingsRow(
                    icon = Icons.Outlined.Devices,
                    title = stringResource(R.string.devices_title),
                    subtitle = stringResource(R.string.devices_profile_subtitle),
                    onClick = it,
                )
            }
            onOpenSync?.let {
                SettingsRow(
                    icon = Icons.Outlined.Sync,
                    title = stringResource(R.string.profile_open_sync),
                    onClick = it,
                )
            }
            onOpenSyncSettings?.let {
                SettingsRow(
                    icon = Icons.Outlined.Settings,
                    title = stringResource(R.string.profile_settings_section),
                    subtitle = stringResource(R.string.profile_settings_subtitle),
                    onClick = it,
                )
            }
            onOpenDataStorage?.let {
                SettingsRow(
                    icon = Icons.Outlined.Storage,
                    title = stringResource(R.string.data_storage_title),
                    onClick = it,
                )
            }
            onOpenAlerts?.let {
                SettingsRow(
                    icon = Icons.Outlined.NotificationsActive,
                    title = stringResource(R.string.alerts_title),
                    subtitle = stringResource(R.string.profile_alerts_subtitle),
                    onClick = it,
                )
            }
            onOpenServerNotifications?.let {
                SettingsRow(
                    icon = Icons.Outlined.CloudSync,
                    title = stringResource(R.string.notifications_settings_title),
                    subtitle = stringResource(R.string.profile_server_notifications_subtitle),
                    onClick = it,
                )
            }
            onOpenAccessibility?.let {
                SettingsRow(
                    icon = Icons.Outlined.Accessibility,
                    title = stringResource(R.string.profile_accessibility_section),
                    onClick = it,
                )
            }
            SettingsRow(
                icon = Icons.Outlined.Lock,
                title = stringResource(R.string.profile_privacy_section),
                onClick = onOpenPrivacy,
            )
            SettingsRow(
                icon = Icons.Outlined.Info,
                title = stringResource(R.string.profile_about_section),
                onClick = onOpenAbout,
                showDivider = false,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ConnectionSection(
    connectionLabel: String?,
    connectionId: String?,
    onSwitchConnection: (() -> Unit)?,
    onDisconnect: (() -> Unit)?,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.profile_connection_section),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        connectionLabel?.let {
            Text(stringResource(R.string.profile_server, it), style = MaterialTheme.typography.bodyMedium)
        }
        connectionId?.let {
            Text(
                stringResource(R.string.profile_connection_id, it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.size(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onSwitchConnection?.let {
                OutlinedButton(onClick = it) {
                    Icon(Icons.Outlined.SwapHoriz, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.dashboard_switch))
                }
            }
            onDisconnect?.let {
                TextButton(onClick = it) {
                    Text(stringResource(R.string.dashboard_disconnect))
                }
            }
        }
    }
}

/** The in-profile consequence of a cleartext connection, with the one action
 *  that turns the exception off. */
@Composable
private fun CleartextWarning(
    allowed: Boolean,
    onRequireHttps: (() -> Unit)?,
) {
    var confirming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.profile_cleartext_title), style = MaterialTheme.typography.titleSmall)
        }
        Text(
            stringResource(R.string.profile_cleartext_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!allowed) {
            Text(
                stringResource(R.string.profile_cleartext_blocked),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (onRequireHttps != null) {
            TextButton(onClick = { confirming = true }) {
                Text(stringResource(R.string.profile_cleartext_require_https))
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.profile_cleartext_require_https_title)) },
            text = { Text(stringResource(R.string.profile_cleartext_require_https_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onRequireHttps?.invoke()
                    },
                ) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/** A transparent group of [SettingsRow]s — no card chrome; rows are
 *  separated by inset hairline dividers (the modern settings-list look). */
@Composable
private fun SettingsSection(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        content()
    }
}

/** Profile's Simple/Advanced pick, compact: one row showing the current
 *  level; tapping opens a dropdown with the two options (the expanded
 *  [AppModeSection] stays in the onboarding wizard, where it is the main
 *  content). */
@Composable
private fun ModeRowWithMenu(
    mode: UiMode,
    onSelect: (UiMode) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        SettingsRow(
            icon = Icons.Outlined.Tune,
            title = stringResource(R.string.app_mode_title),
            subtitle =
                stringResource(
                    if (mode == UiMode.SIMPLE) R.string.mode_simple else R.string.mode_advanced,
                ),
            onClick = { menuOpen = true },
            showDivider = false,
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            ModeMenuOption(
                label = stringResource(R.string.mode_simple),
                hint = stringResource(R.string.mode_simple_hint),
                selected = mode == UiMode.SIMPLE,
                onClick = {
                    menuOpen = false
                    onSelect(UiMode.SIMPLE)
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ModeMenuOption(
                label = stringResource(R.string.mode_advanced),
                hint = stringResource(R.string.mode_advanced_hint),
                selected = mode == UiMode.ADVANCED,
                onClick = {
                    menuOpen = false
                    onSelect(UiMode.ADVANCED)
                },
            )
        }
    }
}

@Composable
private fun currentThemeLabel(theme: UiTheme): String =
    when (theme) {
        UiTheme.AURORA -> stringResource(R.string.theme_aurora)
        UiTheme.TEAL -> stringResource(R.string.theme_teal)
        UiTheme.MATERIAL_YOU -> stringResource(R.string.theme_material_you)
    }

/** Profile's Appearance pick, compact: one row showing the current theme;
 *  tapping opens a dropdown with the three presets (swatch + name + check). */
@Composable
private fun ThemeRowWithMenu(
    theme: UiTheme,
    onSelect: (UiTheme) -> Unit,
    showDivider: Boolean = true,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        SettingsRow(
            icon = Icons.Outlined.Palette,
            title = stringResource(R.string.appearance_title),
            subtitle = currentThemeLabel(theme),
            onClick = { menuOpen = true },
            showDivider = showDivider,
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            ThemeMenuOption(
                label = currentThemeLabel(UiTheme.AURORA),
                swatch = SwatchColors(AuroraLightColors.primary, AuroraLightColors.primaryContainer, AuroraDarkColors.primary),
                selected = theme == UiTheme.AURORA,
                onClick = {
                    menuOpen = false
                    onSelect(UiTheme.AURORA)
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ThemeMenuOption(
                label = currentThemeLabel(UiTheme.TEAL),
                swatch = SwatchColors(HALightColors.primary, HALightColors.primaryContainer, HADarkColors.primary),
                selected = theme == UiTheme.TEAL,
                onClick = {
                    menuOpen = false
                    onSelect(UiTheme.TEAL)
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ThemeMenuOption(
                label = currentThemeLabel(UiTheme.MATERIAL_YOU),
                swatch = SwatchColors(Color(0xFF5B69E0), Color(0xFFD8DEFF), Color(0xFFBEC2FF)),
                selected = theme == UiTheme.MATERIAL_YOU,
                onClick = {
                    menuOpen = false
                    onSelect(UiTheme.MATERIAL_YOU)
                },
            )
        }
    }
}

/** Profile's Language pick (Android 13+): one row showing the current
 *  language; tapping opens a dropdown (System default followed by every
 *  registry entry in [AppLocales], named in the current UI language).
 *  Uses the platform LocaleManager — the choice persists system-side and
 *  syncs with the per-app language setting. Hidden below Android 13, where
 *  the system language governs. */
@Composable
private fun LanguageRowWithMenu() {
    val context = LocalContext.current
    val currentTag = currentAppLocaleTag(context)
    val currentLocale = AppLocales.shipped.firstOrNull { it.tag == currentTag }
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        SettingsRow(
            icon = Icons.Outlined.Language,
            title = stringResource(R.string.settings_language_title),
            subtitle =
                if (currentLocale == null) {
                    stringResource(R.string.language_system)
                } else {
                    stringResource(currentLocale.labelRes)
                },
            onClick = { menuOpen = true },
            showDivider = false,
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            ModeMenuOption(
                label = stringResource(R.string.language_system),
                selected = currentTag.isEmpty(),
                onClick = {
                    menuOpen = false
                    setAppLocale(context, "")
                },
            )
            AppLocales.shipped.forEach { locale ->
                ModeMenuOption(
                    label = stringResource(locale.labelRes),
                    selected = currentTag == locale.tag,
                    onClick = {
                        menuOpen = false
                        setAppLocale(context, locale.tag)
                    },
                )
            }
        }
    }
}

private fun currentAppLocaleTag(context: android.content.Context): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context
            .getSystemService(android.app.LocaleManager::class.java)
            .applicationLocales
            .toLanguageTags()
    } else {
        androidx.appcompat.app.AppCompatDelegate
            .getApplicationLocales()
            .toLanguageTags()
    }

private fun setAppLocale(
    context: android.content.Context,
    tag: String,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.getSystemService(android.app.LocaleManager::class.java).applicationLocales =
            if (tag.isEmpty()) {
                android.os.LocaleList.getEmptyLocaleList()
            } else {
                android.os.LocaleList.forLanguageTags(tag)
            }
    } else {
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
            if (tag.isEmpty()) {
                androidx.core.os.LocaleListCompat
                    .getEmptyLocaleList()
            } else {
                androidx.core.os.LocaleListCompat
                    .forLanguageTags(tag)
            },
        )
    }
}

/** A dropdown option with a bold label, one-line hint, and a trailing check
 *  on the selected one — reads as a choice, not a paragraph. */
@Composable
private fun ModeMenuOption(
    label: String,
    hint: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        modifier = Modifier.heightIn(min = 64.dp),
        text = {
            Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                hint?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        trailingIcon = {
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        },
        onClick = onClick,
    )
}

@Composable
private fun ThemeMenuOption(
    label: String,
    swatch: SwatchColors,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        modifier = Modifier.heightIn(min = 56.dp),
        text = {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemeSwatch(swatch)
                Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
        },
        trailingIcon = {
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        },
        onClick = onClick,
    )
}

private data class SwatchColors(
    val primary: Color,
    val container: Color,
    val dark: Color,
)

@Composable
private fun ThemeSwatch(swatch: SwatchColors) {
    Canvas(Modifier.size(width = 34.dp, height = 20.dp)) {
        drawCircle(swatch.dark, radius = 9.dp.toPx(), center = center.copy(x = 9.dp.toPx()))
        drawCircle(swatch.primary, radius = 9.dp.toPx(), center = center.copy(x = 17.dp.toPx()))
        drawCircle(swatch.container, radius = 5.dp.toPx(), center = center.copy(x = 17.dp.toPx()))
    }
}

/** A single tappable settings row: leading icon, title (+ optional subtitle),
 *  trailing chevron, and an inset divider underneath unless it is the group's
 *  last row ([showDivider] = false). */
@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    showDivider: Boolean = true,
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                subtitle?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 40.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

/** Plain-language OSS notice shown from About › Open-source licenses. */
@Composable
fun OpenSourceLicensesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_about_licenses)) },
        text = { Text(stringResource(R.string.profile_about_licenses_body)) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}
