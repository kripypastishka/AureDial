package dev.auredial.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun RecordingPage(back: () -> Unit, link: RecordingLink?, inCall: Boolean, notify: (Int) -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val archive = remember(context) { RecordingArchive(context) }
    val scope = rememberCoroutineScope()
    val revisions by archive.revisions.collectAsStateWithLifecycle()
    var recordings by remember { mutableStateOf<List<ArchivedRecording>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    var explain by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var transferMessage by rememberSaveable { mutableIntStateOf(0) }
    val player = remember(context) { RecordingPlayer(context) { transferMessage = R.string.recording_play_error } }
    val latestCall by rememberUpdatedState(inCall)
    DisposableEffect(player) { onDispose { player.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.stop() }
    LaunchedEffect(inCall) { if (inCall) player.stop() }
    LaunchedEffect(revisions) { recordings = archive.list() }
    val selected = recordings.firstOrNull { it.id == selectedId }
    val visible = remember(recordings, query, link) {
        val term = query.trim()
        recordings.filter { recording ->
            (link == null || (recording.call?.let { it.key == link.key && it.date == link.date } == true)) &&
                listOfNotNull(recording.name, recording.call?.name, recording.call?.number).any { it.contains(term, true) }
        }
    }

    fun runArchive(error: Int, operation: suspend () -> Unit) {
        if (pending) return
        pending = true
        scope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (selectedId == null) notify(error) else transferMessage = error
            } finally {
                pending = false
            }
        }
    }

    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runArchive(R.string.recording_import_error) {
            archive.import(uri, link)
            query = ""
        }
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        val id = exportId
        exportId = null
        if (result.resultCode == Activity.RESULT_OK && uri != null && id != null) {
            runArchive(R.string.recording_export_error) {
                val recording = archive.list().first { it.id == id }
                archive.export(recording, uri)
                transferMessage = R.string.recording_exported
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            PageTop(stringResource(if (link == null) R.string.recording_title else R.string.recordings_of_call), back)
        }
        if (link != null) item {
            Text(link.name ?: link.number.ifBlank { stringResource(R.string.unknown_caller) },
                style = MaterialTheme.typography.headlineSmall)
            Text(formatRecordingDate(link.date), color = scheme.onSurfaceVariant)
        }
        item {
            AureAction(stringResource(R.string.import_audio), {
                if (runCatching { importFile.launch(arrayOf("audio/*")) }.isFailure) notify(R.string.action_failed)
            }, Modifier.fillMaxWidth(), R.drawable.aure_plus, enabled = !pending)
        }
        item {
            AureCard {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.recording_unavailable), color = scheme.onSurfaceVariant)
                    TextButton(onClick = { explain = true }) { Text(stringResource(R.string.recording_why)) }
                }
            }
        }
        if (pending) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (recordings.isNotEmpty()) item {
            OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.search_recordings)) },
                leadingIcon = { AureGlyph(R.drawable.aure_search) }, singleLine = true, shape = AureShapes.medium)
        }
        if (visible.isEmpty()) item {
            AureEmpty(R.drawable.aure_record,
                stringResource(if (query.isBlank()) R.string.recordings_empty else R.string.search_empty))
        }
        items(visible, key = { it.id }) { recording ->
            AureCard {
                AureOption(recording.name, R.drawable.aure_record, onClick = { selectedId = recording.id },
                    subtitle = listOfNotNull(recording.call?.name ?: recording.call?.number?.takeIf(String::isNotBlank),
                        formatRecordingDate(recording.call?.date ?: recording.importedAt),
                        formatRecordingTime(recording.durationMs)).joinToString(" · "))
            }
        }
    }
    if (explain) {
        AureSheet({ explain = false }) {
            Text(stringResource(R.string.recording_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.recording_explain), color = scheme.onSurfaceVariant)
            Text(stringResource(R.string.recording_system_import), color = scheme.onSurfaceVariant)
            AureAction(stringResource(R.string.close_details), { explain = false }, Modifier.fillMaxWidth())
        }
    }
    if (selected != null) {
        fun close() {
            if (!pending) {
                player.stop()
                selectedId = null
                transferMessage = 0
                removing = false
            }
        }
        AureSheet(onDismiss = ::close) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(selected.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                AureIconButton(R.drawable.aure_close, stringResource(R.string.close_details), ::close, enabled = !pending)
            }
            Text(listOfNotNull(selected.call?.name, selected.call?.number?.takeIf(String::isNotBlank),
                formatRecordingDate(selected.call?.date ?: selected.importedAt),
                Formatter.formatShortFileSize(context, selected.bytes)).joinToString(" · "), color = scheme.onSurfaceVariant)
            val audio = player.state
            var dragging by remember(selected.id) { mutableStateOf<Float?>(null) }
            LaunchedEffect(audio.playing) {
                while (audio.playing) {
                    delay(200)
                    player.updatePosition()
                }
            }
            val position = dragging ?: audio.position.toFloat()
            Slider(position.coerceIn(0f, selected.durationMs.toFloat()), onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { player.seek(it.toInt()) }; dragging = null },
                valueRange = 0f..selected.durationMs.toFloat(), enabled = audio.ready && !inCall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatRecordingTime(position.toLong()), style = MaterialTheme.typography.labelLarge)
                Text(formatRecordingTime(selected.durationMs), style = MaterialTheme.typography.labelLarge,
                    color = scheme.onSurfaceVariant)
            }
            if (inCall) Text(stringResource(R.string.recording_call_playback), color = scheme.onSurfaceVariant)
            if (transferMessage != 0) Text(stringResource(transferMessage), color = scheme.onSurfaceVariant)
            AureAction(
                stringResource(if (audio.playing) R.string.recording_pause else R.string.recording_play),
                onClick = {
                    transferMessage = 0
                    player.toggle(archive.audioFile(selected)) { !latestCall }
                },
                modifier = Modifier.fillMaxWidth(), icon = if (audio.playing) R.drawable.aure_pause else R.drawable.aure_play,
                enabled = !inCall && !audio.loading && !pending,
            )
            AureCard {
                AureOption(stringResource(R.string.recording_export), R.drawable.aure_out, onClick = {
                    if (!pending && runCatching {
                        exportId = selected.id
                        transferMessage = 0
                        exportFile.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(selected.mime).putExtra(Intent.EXTRA_TITLE, selected.name))
                    }.isFailure) notify(R.string.action_failed)
                })
                AureOption(stringResource(R.string.recording_delete), R.drawable.aure_trash, onClick = {
                    if (!pending) removing = true
                }, tint = scheme.error)
            }
        }
    }
    if (removing && selected != null) {
        AlertDialog(
            onDismissRequest = { if (!pending) removing = false },
            title = { Text(stringResource(R.string.recording_delete_confirm)) },
            text = { Text(stringResource(R.string.recording_delete_note)) },
            confirmButton = { TextButton(enabled = !pending, onClick = {
                runArchive(R.string.recording_delete_error) {
                    player.stop()
                    archive.remove(selected)
                    removing = false
                    transferMessage = 0
                    selectedId = null
                }
            }) { Text(stringResource(R.string.recording_delete)) } },
            dismissButton = { TextButton(onClick = { removing = false }, enabled = !pending) {
                Text(stringResource(R.string.cancel_action))
            } },
        )
    }
}

internal fun formatRecordingTime(ms: Long): String =
    String.format(Locale.ROOT, "%02d:%02d", ms / 60_000, ms / 1000 % 60)

private fun formatRecordingDate(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    .format(Date(ms))

private data class PlaybackState(val loading: Boolean = false, val ready: Boolean = false,
                                 val playing: Boolean = false, val position: Int = 0)

private class RecordingPlayer(context: Context, private val onError: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var player: MediaPlayer? = null
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener { if (it < 0) pause() }.build()
    var state by mutableStateOf(PlaybackState())
        private set

    fun toggle(file: File, canPlay: () -> Boolean) {
        if (!canPlay() || audio.mode != AudioManager.MODE_NORMAL) return
        val current = player
        if (current != null && state.ready) {
            if (state.playing) pause() else start(current, canPlay)
            return
        }
        stop()
        val opened = MediaPlayer()
        player = opened
        state = PlaybackState(loading = true)
        if (runCatching {
            opened.setAudioAttributes(attributes)
            opened.setDataSource(file.absolutePath)
            opened.setOnPreparedListener {
                if (player === opened) {
                    state = PlaybackState(ready = true)
                    start(opened, canPlay)
                }
            }
            opened.setOnCompletionListener {
                if (player === opened) {
                    opened.seekTo(0)
                    state = PlaybackState(ready = true)
                    audio.abandonAudioFocusRequest(focus)
                }
            }
            opened.setOnErrorListener { _, _, _ ->
                if (player === opened) fail()
                true
            }
            opened.prepareAsync()
        }.isFailure) fail()
    }

    private fun start(media: MediaPlayer, canPlay: () -> Boolean) {
        if (!canPlay() || audio.mode != AudioManager.MODE_NORMAL) return
        if (runCatching {
            check(audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            media.start()
        }.isFailure) {
            fail()
        } else {
            state = state.copy(playing = true)
        }
    }

    private fun pause() {
        if (state.playing) {
            runCatching { player?.pause() }
            updatePosition()
            state = state.copy(playing = false)
        }
        audio.abandonAudioFocusRequest(focus)
    }

    fun updatePosition() {
        if (state.ready) runCatching { player?.currentPosition }.getOrNull()?.let {
            state = state.copy(position = it)
        }
    }

    fun seek(position: Int) {
        if (!state.ready) return
        if (runCatching { player?.seekTo(position) }.isSuccess) state = state.copy(position = position) else fail()
    }

    fun stop() {
        val current = player
        player = null
        current?.release()
        audio.abandonAudioFocusRequest(focus)
        state = PlaybackState()
    }

    private fun fail() {
        stop()
        onError()
    }
}
