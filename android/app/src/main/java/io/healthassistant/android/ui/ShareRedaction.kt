package io.healthassistant.android.ui

/** The share code and the link token never reach a log line. */
object ShareRedaction {
    fun forLog(value: String?): String = if (value.isNullOrBlank()) "" else "[redacted]"
}
