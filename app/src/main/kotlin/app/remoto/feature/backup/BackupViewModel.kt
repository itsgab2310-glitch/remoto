package app.remoto.feature.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.R
import app.remoto.core.data.backup.BackupCodec
import app.remoto.core.data.backup.BackupContents
import app.remoto.core.data.backup.BackupError
import app.remoto.core.data.backup.BackupParseResult
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/** Outcome messages of the backup screen. */
enum class BackupMessage(@param:StringRes @get:StringRes val textRes: Int, val isError: Boolean) {
    EXPORTED(R.string.backup_exported, false),
    RESTORED(R.string.backup_restored, false),
    EXPORT_FAILED(R.string.backup_export_failed, true),
    READ_FAILED(R.string.backup_read_failed, true),
    UNREADABLE(R.string.backup_error_unreadable, true),
    NOT_A_BACKUP(R.string.backup_error_not_backup, true),
    NEWER_VERSION(R.string.backup_error_newer, true),
    EMPTY(R.string.backup_error_empty, true),
    TOO_LARGE(R.string.backup_error_too_large, true),
}

fun BackupError.toMessage(): BackupMessage = when (this) {
    BackupError.UNREADABLE -> BackupMessage.UNREADABLE
    BackupError.NOT_A_BACKUP -> BackupMessage.NOT_A_BACKUP
    BackupError.NEWER_VERSION -> BackupMessage.NEWER_VERSION
    BackupError.EMPTY -> BackupMessage.EMPTY
    BackupError.TOO_LARGE -> BackupMessage.TOO_LARGE
}

/**
 * @property pending a parsed file waiting for the user's confirmation (preview dialog).
 */
data class BackupUiState(
    val busy: Boolean = false,
    val pending: BackupContents? = null,
    val mode: RestoreMode = RestoreMode.MERGE,
    val message: BackupMessage? = null,
)

sealed interface BackupEvent {
    /** Show the share sheet for the scenes file. */
    data class Share(val intent: Intent) : BackupEvent
}

/** Backup screen: export via SAF, import with validation + preview, share scenes. */
@HiltViewModel
class BackupViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val manager: BackupManager,
) : ViewModel() {

    private val _state = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _state.asStateFlow()

    private val _events = Channel<BackupEvent>(Channel.BUFFERED)
    val events: Flow<BackupEvent> = _events.receiveAsFlow()

    /** Writes the full backup to [uri] (from `ACTION_CREATE_DOCUMENT`). */
    fun exportTo(uri: Uri) = work {
        val text = manager.exportAll()
        val ok = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null }.getOrDefault(false)
        }
        message(if (ok) BackupMessage.EXPORTED else BackupMessage.EXPORT_FAILED)
    }

    /** Reads and validates [uri] (from `ACTION_OPEN_DOCUMENT`); a valid file opens the preview. */
    fun importFrom(uri: Uri) = work {
        val text = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = input.readNBytesCompat(BackupCodec.MAX_BYTES + 1)
                    String(bytes, Charsets.UTF_8)
                }
            }.getOrNull()
        }
        if (text == null) return@work message(BackupMessage.READ_FAILED)
        onFileText(text)
    }

    /** Validates already-read file content. */
    fun onFileText(text: String) {
        when (val result = manager.parse(text)) {
            is BackupParseResult.Ok -> _state.update { it.copy(pending = result.contents, mode = RestoreMode.MERGE, message = null) }
            is BackupParseResult.Invalid -> message(result.error.toMessage())
        }
    }

    fun setMode(mode: RestoreMode) = _state.update { it.copy(mode = mode) }

    fun dismissPreview() = _state.update { it.copy(pending = null) }

    fun confirmRestore() {
        val contents = _state.value.pending ?: return
        val mode = _state.value.mode
        _state.update { it.copy(pending = null) }
        work {
            manager.restore(contents, mode)
            message(BackupMessage.RESTORED)
        }
    }

    /** Writes the scenes to a cache file and asks to share it. */
    fun shareScenes() = work {
        val text = manager.exportScenes()
        val uri = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
                val file = File(dir, context.getString(R.string.backup_scenes_file_name)).apply { writeText(text) }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
        }
        if (uri == null) return@work message(BackupMessage.EXPORT_FAILED)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/json")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        _events.send(BackupEvent.Share(Intent.createChooser(send, context.getString(R.string.backup_share_chooser))))
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun message(message: BackupMessage) = _state.update { it.copy(message = message) }

    private fun work(block: suspend () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            try {
                block()
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private companion object {
        /** Under `cacheDir`; must match `res/xml/file_paths.xml`. */
        const val EXPORT_DIR = "exports"
    }
}

/** Reads at most [limit] bytes (InputStream.readNBytes is API 33+). */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
