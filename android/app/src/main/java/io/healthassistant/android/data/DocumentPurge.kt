package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.shared.data.cache.DocumentByteStore
import java.io.File

/**
 * The minimum document cleanup on disconnect: drop the downloaded byte store
 * and the viewer copies under `cacheDir/documents`. The full per-connection
 * purge lands later; this must never leave a just-disconnected patient's
 * document bytes behind.
 */
object DocumentPurge {
    fun purge(
        context: Context,
        byteStore: DocumentByteStore,
    ) {
        byteStore.clear()
        File(context.applicationContext.cacheDir, VIEWER_DIR).deleteRecursively()
    }

    const val VIEWER_DIR = "documents"
}
