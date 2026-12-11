package io.healthassistant.android.intake

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.healthassistant.android.R
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.MutationQueueProvider
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * Share-sheet entry point. Reads the shared PDF/image bytes through the same
 * validation and durable queue as the Documents hub, targets the active patient
 * by default, and finishes without opening the app UI.
 */
class ShareIntakeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val files = ShareIntentParse.parse(intent)
        if (files.isEmpty()) {
            finish()
            return
        }
        val provider = GlobalContext.get().get<MutationQueueProvider>()
        val credentials = GlobalContext.get().get<CredentialStore>()
        val uploader = provider.documentUploads(this)
        lifecycleScope.launch {
            val results =
                DocumentIntake(uploader).enqueue(
                    files = files,
                    resolver = contentResolver,
                    targetConnectionId = credentials.load()?.integrationId,
                )
            Toast.makeText(this@ShareIntakeActivity, summary(results), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun summary(results: List<IntakeResult>): String {
        val queued = results.filterIsInstance<IntakeResult.Queued>()
        return when {
            queued.isNotEmpty() -> getString(R.string.documents_upload_queued, queued.first().filename)
            results.any { it is IntakeResult.TooLarge } -> getString(R.string.documents_upload_too_large)
            results.any { it is IntakeResult.UnsupportedType } -> getString(R.string.share_intake_unsupported)
            else ->
                getString(
                    R.string.documents_upload_failed,
                    (results.firstOrNull { it is IntakeResult.Failed } as? IntakeResult.Failed)?.message.orEmpty(),
                )
        }
    }
}
