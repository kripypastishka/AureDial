package dev.auredial.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.Serializable
import java.util.UUID

internal data class RecordingLink(
    val key: String, val date: Long, val number: String, val name: String?,
) : Serializable

internal data class ArchivedRecording(
    val id: String,
    val name: String,
    val mime: String,
    val importedAt: Long,
    val durationMs: Long,
    val bytes: Long,
    val call: RecordingLink?,
)

/** Files remain private. A directory becomes visible only after a complete, valid import. */
internal class RecordingArchive(context: Context) {
    private val context = context.applicationContext
    private val root = File(this.context.filesDir, "recordings")
    private val resolver get() = context.contentResolver

    val revisions = changes.asStateFlow()

    suspend fun list(): List<ArchivedRecording> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            root.listFiles().orEmpty().mapNotNull { dir ->
                if (dir.name.startsWith(".import-") || dir.name.startsWith(".delete-")) {
                    dir.deleteRecursively()
                    return@mapNotNull null
                }
                if (!validId(dir.name) || !File(dir, "audio").isFile) return@mapNotNull null
                runCatching { readMetadata(dir) }.getOrNull()
            }.sortedByDescending { it.importedAt }
        }
    }

    suspend fun import(source: Uri, call: RecordingLink?): ArchivedRecording = withContext(Dispatchers.IO) {
        synchronized(lock) {
            require(source.scheme == "content")
            if (!root.isDirectory && !root.mkdirs()) throw IOException("Recording directory unavailable")
            val id = UUID.randomUUID().toString()
            val staging = File(root, ".import-" + id)
            if (!staging.mkdir()) throw IOException("Recording staging directory unavailable")
            try {
                val audio = File(staging, "audio")
                resolver.openInputStream(source)?.use { input ->
                    audio.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IOException("Unable to read selected document")
                val media = MediaMetadataRetriever()
                val duration: Long
                val mime: String
                try {
                    media.setDataSource(audio.absolutePath)
                    if (media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes" ||
                        media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                    ) throw IOException("The document is not an audio recording")
                    duration = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
                        ?: throw IOException("Invalid recording duration")
                    mime = resolver.getType(source)?.takeIf { it.startsWith("audio/") }
                        ?: media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.takeIf { it.startsWith("audio/") }
                        ?: "audio/*"
                } finally {
                    media.release()
                }
                val recording = ArchivedRecording(
                    id, documentName(source, mime), mime, System.currentTimeMillis(), duration, audio.length(), call,
                )
                File(staging, "info.json").writeText(metadata(recording).toString())
                if (!staging.renameTo(File(root, id))) throw IOException("Unable to finish import")
                changes.value++
                recording
            } finally {
                if (staging.exists()) staging.deleteRecursively()
            }
        }
    }

    suspend fun export(recording: ArchivedRecording, destination: Uri) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            require(destination.scheme == "content")
            try {
                audioFile(recording).inputStream().use { input ->
                    resolver.openOutputStream(destination, "wt")?.use { output -> input.copyTo(output) }
                        ?: throw IOException("Unable to save the exported document")
                }
            } catch (error: Exception) {
                // ACTION_CREATE_DOCUMENT returns a newly created document.
                runCatching { DocumentsContract.deleteDocument(resolver, destination) }
                throw error
            }
        }
    }

    suspend fun remove(recording: ArchivedRecording) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val dir = audioFile(recording).parentFile ?: throw IOException("Recording directory unavailable")
            val trash = File(root, ".delete-" + recording.id)
            if (!dir.renameTo(trash)) throw IOException("Unable to remove recording")
            changes.value++
            trash.deleteRecursively()
        }
    }

    fun audioFile(recording: ArchivedRecording): File {
        require(validId(recording.id))
        return File(File(root, recording.id), "audio")
    }

    private fun documentName(source: Uri, mime: String): String {
        val name = resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.take(160)?.map {
            if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it == '/' || it == '\\') '_' else it
        }?.joinToString("")?.trim()?.trim('.')?.takeIf(String::isNotBlank)
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { "." + it }.orEmpty()
        return name ?: context.getString(R.string.audio_file_name) + extension
    }

    private fun metadata(recording: ArchivedRecording) = JSONObject().apply {
        put("name", recording.name)
        put("mime", recording.mime)
        put("imported", recording.importedAt)
        put("duration", recording.durationMs)
        put("bytes", recording.bytes)
        recording.call?.let { call ->
            put("call", JSONObject().apply {
                put("key", call.key)
                put("date", call.date)
                put("number", call.number)
                put("name", call.name)
            })
        }
    }

    private fun readMetadata(dir: File): ArchivedRecording {
        val json = JSONObject(File(dir, "info.json").readText())
        val call = json.optJSONObject("call")?.let {
            RecordingLink(it.getString("key"), it.getLong("date"), it.getString("number"),
                it.optString("name").takeIf(String::isNotBlank))
        }
        return ArchivedRecording(dir.name, json.getString("name"), json.getString("mime"),
            json.getLong("imported"), json.getLong("duration"), json.getLong("bytes"), call)
    }

    private companion object {
        val lock = Any()
        val changes = MutableStateFlow(0)
        fun validId(id: String): Boolean = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
    }
}
