package io.healthassistant.android.data

import android.content.Context
import io.healthassistant.shared.data.cache.DocumentByteStore

/**
 * Document-byte cleanup for one connection: drop its downloaded `ha_docs`
 * bytes and viewer copies only, never another patient's. [ConnectionPurger]
 * runs this as part of the full per-connection erase.
 */
object DocumentPurge {
    /** One cached document of the connection being removed. */
    data class Target(
        val docId: String,
    )

    fun purge(
        context: Context,
        byteStore: DocumentByteStore,
        documents: List<Target>,
    ) {
        documents.forEach { doc ->
            byteStore.delete(doc.docId)
            DocumentOpener.purgeDocumentCopies(context, doc.docId)
        }
    }

    const val VIEWER_DIR = "documents"
}
