package dev.drumpads

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.platform.LocalContext

/** Keep both launchers in the root composition while the system picker is open. */
@Composable
internal fun ProjectTransfer(s: Studio, show: Boolean, close: () -> Unit, opened: () -> Unit) {
    val book = s.book
    val resolver = LocalContext.current.applicationContext.contentResolver
    var includeLoop by rememberSaveable(book.song.id) { mutableStateOf(true) }
    // The system picker may outlive this Activity. Wait for the original
    // project and its editor to be restored before using the returned URI.
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf(false) }
    var linked by rememberSaveable { mutableStateOf<String?>(null) }
    var destination by rememberSaveable { mutableStateOf<Uri?>(null) }
    var incoming by rememberSaveable { mutableStateOf<Uri?>(null) }
    val writer = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destination = it }
    val reader = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { incoming = it }
    LaunchedEffect(destination, book.loaded, s.ready, s.error) {
        val uri = destination ?: return@LaunchedEffect
        if (!book.loaded || (!s.ready && s.error == null)) return@LaunchedEffect
        destination = null
        if (source != book.song.id || !s.ready) {
            book.notice("Откройте исходный проект и повторите экспорт")
        } else {
            book.exportProject(s.editorState(draft, linked)) {
                checkNotNull(resolver.openOutputStream(uri, "wt"))
            }
        }
    }
    LaunchedEffect(incoming, book.loaded) {
        val uri = incoming ?: return@LaunchedEffect
        if (!book.loaded) return@LaunchedEffect
        incoming = null
        book.importProject({ checkNotNull(resolver.openInputStream(uri)) }, opened)
    }
    val progress = book.transfer
    val error = book.transferError
    if (progress != null) {
        Dialog(onDismissRequest = {}) {
            Surface(shape = rounded, color = surface) {
                Row(Modifier.padding(22.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(progress)
                }
            }
        }
    } else if (error != null) {
        AlertDialog(onDismissRequest = book::clearTransferError, title = { Text("Перенос проекта") },
            text = { Text(error) }, confirmButton = {
                TextButton(onClick = book::clearTransferError) { Text("Закрыть") }
            })
    } else if (show) {
        val song = book.song
        val available = book.loaded && !s.recording && !book.audio.exporting
        Sheet("Перенос проекта", close) {
            Text(song.name, color = mint, fontWeight = FontWeight.Bold)
            Note("Дорожки ${song.tracks.size}  ·  Паттерны ${song.patterns.size}  ·  WAV ${s.custom.size}")
            Note("Один файл .drumpads содержит всю композицию, библиотеку паттернов, настройки микшера и все пользовательские WAV, в том числе со скрытых пэдов.")
            if (s.pattern.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(includeLoop, role = Role.Checkbox) { includeLoop = it },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeLoop, null)
                    Spacer(Modifier.width(10.dp))
                    Text("Включить рабочий луп")
                }
            }
            Choice("Экспорт проекта", true, Modifier.fillMaxWidth(), available && s.ready) {
                s.tick()
                if (s.ready && !s.recording) {
                    s.command(Cmd.Stop)
                    book.audio.stop()
                    source = song.id
                    draft = includeLoop && s.pattern.isNotEmpty()
                    linked = if (draft) book.editBeat?.id else null
                    close()
                    val filename = song.name.map { c ->
                        if (c in "/\\:*?\"<>|" || c.isISOControl()) '_' else c
                    }.joinToString("").trim(' ', '.').ifBlank { "DrumPads" }
                    writer.launch(filename + ".drumpads")
                }
            }
            HorizontalLine()
            Note("На другом телефоне выберите файл .drumpads. Приложение откроет его как новый проект со своими звуками. Ваши записи останутся на месте.")
            Choice("Импорт проекта", false, Modifier.fillMaxWidth(), available) {
                book.audio.stop()
                s.command(Cmd.Stop)
                close()
                reader.launch(arrayOf("*/*"))
            }
            if (s.recording) Note("Сначала завершите запись.")
        }
    }
}
