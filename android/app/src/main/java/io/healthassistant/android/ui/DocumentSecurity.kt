package io.healthassistant.android.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/**
 * One window flag owner with a reference count: the first secure screen adds
 * FLAG_SECURE and only the last one leaving clears it, so an outgoing screen's
 * dispose cannot unprotect an incoming one.
 */
object DocumentScreenSecurity {
    private val owners = mutableMapOf<Window, Int>()

    @Synchronized
    fun secure(window: Window) {
        val count = owners[window] ?: 0
        owners[window] = count + 1
        if (count == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Synchronized
    fun clear(window: Window) {
        val count = owners[window] ?: return
        if (count <= 1) {
            owners.remove(window)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            owners[window] = count - 1
        }
    }

    @Synchronized
    fun isSecured(window: Window): Boolean = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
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
