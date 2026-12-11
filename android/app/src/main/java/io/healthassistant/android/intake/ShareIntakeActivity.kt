package io.healthassistant.android.intake

import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.healthassistant.android.R
import io.healthassistant.android.data.CredentialStore
import io.healthassistant.android.data.DocumentUploader
import io.healthassistant.android.data.MutationQueueProvider
import io.healthassistant.android.ui.DocumentConnectionOption
import io.healthassistant.android.ui.UploadTargetDialog
import io.healthassistant.android.ui.theme.HATheme
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * Share-sheet entry point. Parses the shared PDF/image streams, shows the same
 * patient chooser as the Documents hub (active patient marked), and stages only
 * after the user picks the patient the file belongs to.
 */
class ShareIntakeActivity : AppCompatActivity() {
    private var files: List<SharedFile> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        files = ShareIntentParse.parse(intent)
        if (files.isEmpty()) {
            finish()
            return
        }
        val provider = GlobalContext.get().get<MutationQueueProvider>()
        val credentials = GlobalContext.get().get<CredentialStore>()
        val uploader = provider.documentUploads(this)
        val connections =
            credentials.loadAll().map { connection ->
                DocumentConnectionOption(connection.integrationId, connection.integrationId.takeLast(8))
            }
        val activeId = credentials.load()?.integrationId
        setContent {
            HATheme {
                var picked by remember { mutableStateOf(false) }
                UploadTargetDialog(
                    connections = connections,
                    activeId = activeId,
                    onPick = { target ->
                        if (!picked) {
                            picked = true
                            enqueue(uploader, target)
                        }
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }

    private fun enqueue(
        uploader: DocumentUploader,
        targetConnectionId: String,
    ) {
        lifecycleScope.launch {
            val results =
                DocumentIntake(uploader).enqueue(
                    files = files,
                    resolver = contentResolver,
                    targetConnectionId = targetConnectionId,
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
