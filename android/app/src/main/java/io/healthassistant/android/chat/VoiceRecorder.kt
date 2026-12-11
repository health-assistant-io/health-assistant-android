package io.healthassistant.android.chat

import android.content.Context
import android.media.MediaRecorder
import java.io.File

data class RecordedAudio(
    val bytes: ByteArray,
    val mime: String = "audio/mp4",
)

/**
 * Minimal MediaRecorder wrapper for the chat composer. Audio is transcribed
 * through the bridge `POST /ai/transcribe` route and is ephemeral server-side;
 * the local capture file is deleted as soon as it is read.
 */
class VoiceRecorder(
    private val context: Context,
) {
    private var recorder: MediaRecorder? = null
    private var output: File? = null

    fun start(): Boolean {
        cancel()
        sweepStaleRecordings()
        val file = File.createTempFile("ha-voice-", ".m4a", context.cacheDir)
        val created =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        return runCatching {
            created.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16_000)
                setAudioEncodingBitRate(64_000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = created
            output = file
            true
        }.getOrElse {
            created.release()
            file.delete()
            false
        }
    }

    fun stop(): RecordedAudio? {
        val active = recorder ?: return null
        val file = output
        recorder = null
        output = null
        val stopped =
            runCatching {
                active.stop()
                true
            }.getOrDefault(false)
        runCatching { active.release() }
        if (!stopped || file == null) {
            file?.delete()
            return null
        }
        val bytes = runCatching { file.readBytes() }.getOrNull()
        file.delete()
        return bytes?.takeIf { it.isNotEmpty() }?.let { RecordedAudio(it) }
    }

    fun cancel() {
        recorder?.let { active -> runCatching { active.stop() } }
        runCatching { recorder?.release() }
        recorder = null
        output?.delete()
        output = null
    }

    private fun sweepStaleRecordings() {
        runCatching {
            context.cacheDir
                .listFiles { file -> file.isFile && file.name.startsWith("ha-voice-") }
                ?.forEach { stale -> stale.delete() }
        }
    }
}
