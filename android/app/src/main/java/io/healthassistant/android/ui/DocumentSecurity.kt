package io.healthassistant.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/** Screens that render patient documents block screenshots/recents previews. */
object DocumentScreenSecurity {
    fun secure(window: android.view.Window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun clear(window: android.view.Window) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

@Composable
fun SecureDocumentScreen() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        window?.let(DocumentScreenSecurity::secure)
        onDispose { window?.let(DocumentScreenSecurity::clear) }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
