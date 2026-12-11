package io.healthassistant.android.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** Document screens block screenshots/recents previews. */
@RunWith(RobolectricTestRunner::class)
class DocumentSecurityTest {
    @Test
    fun `the document screens set and clear FLAG_SECURE`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val window = activity.window

        DocumentScreenSecurity.secure(window)
        assertEquals(
            WindowManager.LayoutParams.FLAG_SECURE,
            window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE,
        )

        DocumentScreenSecurity.clear(window)
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
    }
}
