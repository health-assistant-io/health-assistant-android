package io.healthassistant.android.monitoring

/**
 * Build and OS facts that are safe to put in a diagnostics bundle. Every field
 * comes from the build or the platform — never from user data.
 */
data class DiagnosticsEnvironment(
    val appVersionName: String,
    val appVersionCode: Int,
    val androidApiLevel: Int,
    val buildType: String,
)

/**
 * Builds the shareable diagnostics text from an explicit allowlist.
 *
 * Only the keys written here can appear in the output: build/OS version,
 * outbox counters, sync status classes, aggregate per-type permission counts
 * and error classes.
 * Health values, display names, reading windows, record ids, dead-letter
 * paths/attempt ids, raw server errors and any other free text are never read
 * from [SyncMonitor], so a caller cannot leak them by accident. Dead-letter
 * reasons are reduced to a fixed classification before output.
 *
 * The bundle is built locally; nothing in this class uploads it anywhere.
 */
object DiagnosticsBundleBuilder {
    private val HTTP_STATUS = Regex("""\b([45]\d\d)\b""")

    /** Reduce a free-text dead-letter reason to a fixed, PHI-free class. */
    fun classifyDeadLetterReason(reason: String?): String {
        val text = reason?.lowercase() ?: return "none"
        val status =
            HTTP_STATUS
                .find(text)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
        return when {
            "timeout" in text || "timed out" in text -> "timeout"
            "auth" in text || "unauthori" in text || status == 401 || status == 403 -> "auth"
            status == 429 -> "rate_limited"
            status != null && status >= 500 -> "server_error"
            status != null -> "client_error"
            "network" in text || "connect" in text || "unreachable" in text -> "network"
            else -> "other"
        }
    }

    fun build(
        environment: DiagnosticsEnvironment,
        monitor: SyncMonitor,
        generatedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val fields = linkedMapOf<String, String>()

        fields["app.version"] = environment.appVersionName
        fields["app.versionCode"] = environment.appVersionCode.toString()
        fields["app.buildType"] = environment.buildType
        fields["android.apiLevel"] = environment.androidApiLevel.toString()
        fields["generated.atMs"] = generatedAtMs.toString()

        fields["sync.outbox.pending"] = monitor.outboxPending.toString()
        fields["sync.outbox.deadLettered"] = monitor.outboxDeadLettered.toString()
        monitor.deadLetters
            .groupingBy { classifyDeadLetterReason(it.reason) }
            .eachCount()
            .toSortedMap()
            .forEach { (reasonClass, count) -> fields["deadLetter.reason.$reasonClass"] = count.toString() }

        monitor.progress?.let { progress ->
            fields["sync.progress.active"] = progress.active.toString()
            fields["sync.progress.processed"] = progress.processed.toString()
            fields["sync.progress.total"] = progress.total.toString()
            fields["sync.progress.itemsPerSec"] =
                "%.2f"
                    .format(progress.itemsPerSec(generatedAtMs))
        }

        monitor.sources.forEach { source ->
            val prefix = "source.${source.sourceId}"
            fields["$prefix.available"] = source.available.toString()
            fields["$prefix.permissionsGranted"] = source.permissionsGranted.toString()
            val syncedTotal = source.totalSyncedPerType.values.sum()
            fields["$prefix.syncedTotal"] = "$syncedTotal"
            fields["$prefix.lastSyncStatus"] = statusClass(source.lastSyncStatus)
            source.lastSyncAt?.let { fields["$prefix.lastSyncAgeMs"] = ageMs(it, generatedAtMs) }
            // Aggregate only: no per-type keys, so a type name (e.g. a cycle
            // type) can never reach the shared bundle.
            val health = source.typeHealth.values
            fields["$prefix.types.permissionGranted"] = health.count { it.permissionGranted == true }.toString()
            fields["$prefix.types.permissionDenied"] = health.count { it.permissionGranted == false }.toString()
            health
                .mapNotNull { it.lastErrorClass }
                .groupingBy { it.name }
                .eachCount()
                .toSortedMap()
                .forEach { (errorClass, count) -> fields["$prefix.errorClass.$errorClass"] = count.toString() }
        }

        return fields.entries.joinToString(separator = "\n") { (key, value) -> "$key=$value" }
    }

    private fun statusClass(status: SyncStatus): String =
        when (status) {
            SyncStatus.Idle -> "idle"
            SyncStatus.Reading -> "reading"
            SyncStatus.Syncing -> "syncing"
            is SyncStatus.Success -> "success"
            is SyncStatus.Error -> "error"
            is SyncStatus.BackgroundReadsSkipped ->
                if (status.permissionMissing) "background_permission_missing" else "background_disabled"
        }

    private fun ageMs(
        atMs: Long,
        nowMs: Long,
    ): String = (nowMs - atMs).coerceAtLeast(0).toString()
}
