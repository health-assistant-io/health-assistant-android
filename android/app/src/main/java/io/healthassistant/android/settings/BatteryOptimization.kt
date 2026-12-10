package io.healthassistant.android.settings

/**
 * BUG-017 — the battery-optimization whitelist. The old toggle only persisted a
 * boolean; it never asked the system for the Doze exemption, so the periodic
 * sync worker still got killed. The system is the source of truth
 * (`PowerManager.isIgnoringBatteryOptimizations`); the UI shows that state and
 * a request either shows the system exemption prompt or, when that intent is
 * unavailable, opens the battery-optimization settings (system, then OEM).
 *
 * Pure decision logic (no Android types) so it is unit-testable.
 */
object BatteryOptimization {
    /** What a "allow background" tap should do. */
    enum class Action {
        /** Already exempt or nothing resolvable — no screen to open. */
        NONE,

        /** Launch `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` for this app. */
        REQUEST_EXEMPTION,

        /** Launch `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` (the system list). */
        OPEN_SYSTEM_SETTINGS,

        /** Launch the manufacturer's own power-manager/autostart screen. */
        OPEN_OEM_SETTINGS,
    }

    data class Status(
        val isIgnoringBatteryOptimizations: Boolean,
        val action: Action,
    )

    /**
     * @param isIgnoringBatteryOptimizations the real system state.
     * @param canRequestExemption the exemption intent resolves.
     * @param canOpenSystemSettings the system battery-optimization list resolves.
     * @param hasOemSettings a manufacturer-specific settings intent resolves.
     */
    fun decide(
        isIgnoringBatteryOptimizations: Boolean,
        canRequestExemption: Boolean,
        canOpenSystemSettings: Boolean,
        hasOemSettings: Boolean,
    ): Status =
        when {
            isIgnoringBatteryOptimizations -> Status(true, Action.NONE)
            canRequestExemption -> Status(false, Action.REQUEST_EXEMPTION)
            canOpenSystemSettings -> Status(false, Action.OPEN_SYSTEM_SETTINGS)
            hasOemSettings -> Status(false, Action.OPEN_OEM_SETTINGS)
            else -> Status(false, Action.NONE)
        }
}
