package dev.drumpads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val byStyle = beatTemplates.groupBy { it.style }
private val originalStyles = byStyle.keys.take(12)
private val newStyles = byStyle.keys.drop(12)

@Composable
internal fun TemplatePicker(
    preview: BeatTemplate?,
    ready: Boolean,
    onListen: (BeatTemplate?) -> Unit,
    onChoose: (BeatTemplate) -> Unit,
    close: () -> Unit
) {
    var originalStyle by rememberSaveable {
        mutableStateOf(preview?.style?.takeIf { it in originalStyles } ?: originalStyles.first())
    }
    var newStyle by rememberSaveable {
        mutableStateOf(preview?.style?.takeIf { it in newStyles } ?: newStyles.firstOrNull().orEmpty())
    }
    var showNew by rememberSaveable { mutableStateOf(preview != null && preview.style in newStyles) }
    val style = if (showNew) newStyle else originalStyle
    val changeStyle: (String) -> Unit = { selected ->
        if (style != selected) {
            if (preview != null) onListen(null)
            showNew = selected in newStyles
            if (showNew) newStyle = selected else originalStyle = selected
        }
    }
    val switchGroup: (Boolean) -> Unit = { changeStyle(if (it) newStyle else originalStyle) }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.padding(12.dp), contentAlignment = Alignment.Center) {
            val wide = maxWidth >= 540.dp && maxHeight < 540.dp
            // Reserve room for all three previews before letting the genre grid
            // grow. On short screens both panes can still scroll independently.
            val room = (maxHeight - 20.dp - 48.dp - 12.dp).coerceAtLeast(0.dp)
            val genreHeight = (room - 194.dp).coerceIn(minOf(157.dp, room * .55f), room * .62f)
            val previews: @Composable (Modifier) -> Unit = { modifier ->
                key(style) {
                    TemplateList(style, preview, ready, onListen, onChoose,
                        modifier.verticalScroll(rememberScrollState()))
                }
            }
            Column(
                Modifier.widthIn(max = if (wide) 760.dp else 480.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp)).background(surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Шаблоны ритма", Modifier.weight(1f).padding(start = 4.dp),
                        color = ink, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    IconButton(onClick = close) { Icon(Icons.Default.Close, "Закрыть", tint = ink) }
                }
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GenrePanel(style, showNew, switchGroup, changeStyle, Modifier.weight(.46f))
                        previews(Modifier.weight(.54f))
                    }
                } else {
                    GenrePanel(style, showNew, switchGroup, changeStyle,
                        Modifier.fillMaxWidth().heightIn(max = genreHeight))
                    Spacer(Modifier.height(12.dp))
                    previews(Modifier.fillMaxWidth().weight(1f, fill = false))
                }
            }
        }
    }
}

@Composable
private fun GenrePanel(
    style: String, showNew: Boolean, onGroup: (Boolean) -> Unit,
    onStyle: (String) -> Unit, modifier: Modifier
) {
    val originalScroll = rememberScrollState()
    val newScroll = rememberScrollState()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (newStyles.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().clip(rounded).background(bg).selectableGroup().padding(3.dp)) {
                for (recent in listOf(false, true)) {
                    val active = recent == showNew
                    val title = if (recent) "Новые · ${newStyles.size}" else "Основные · ${originalStyles.size}"
                    Box(
                        Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(11.dp))
                            .background(if (active) mint else bg)
                            .selectable(active, role = Role.Tab) { onGroup(recent) }
                            .padding(horizontal = 3.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(title, color = if (active) bg else ink, textAlign = TextAlign.Center,
                            fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 17.sp)
                    }
                }
            }
        }
        StyleGrid(if (showNew) newStyles else originalStyles, style, onStyle,
            Modifier.fillMaxWidth().verticalScroll(if (showNew) newScroll else originalScroll))
    }
}

@Composable
private fun StyleGrid(styles: List<String>, style: String, onStyle: (String) -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val columns = if (maxWidth < 276.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)) 2 else 3
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            styles.chunked(columns).forEach { genres ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    genres.forEach { genre ->
                        val active = style == genre
                        Box(
                            Modifier.weight(1f).heightIn(min = 48.dp).clip(rounded)
                                .background(if (active) accent else bg)
                                .semantics { selected = active }
                                .clickable(role = Role.Button) { onStyle(genre) }
                                .padding(horizontal = 3.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(genre, color = if (active) bg else ink, textAlign = TextAlign.Center,
                                fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 16.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplateList(
    style: String,
    preview: BeatTemplate?,
    ready: Boolean,
    onListen: (BeatTemplate?) -> Unit,
    onChoose: (BeatTemplate) -> Unit,
    modifier: Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        for (item in byStyle.getValue(style)) {
            val playing = item == preview
            val highlight = if (playing) mint else ink
            val listen = if (playing) "Остановить" else "Прослушать"
            Row(
                Modifier.fillMaxWidth().clip(rounded).background(if (playing) mint.copy(alpha = .11f) else bg)
                    .padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(rounded)
                        .semantics { selected = playing }
                        .clickable(enabled = ready || playing, role = Role.Button, onClickLabel = listen) {
                            onListen(if (playing) null else item)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.padding(horizontal = 6.dp).size(34.dp).clip(CircleShape)
                            .background(if (playing) mint else surface),
                        contentAlignment = Alignment.Center
                    ) {
                        if (playing) Box(Modifier.size(13.dp).background(bg, RoundedCornerShape(2.dp)))
                        else Icon(Icons.Default.PlayArrow, null, tint = if (ready) ink else muted)
                    }
                    Column(Modifier.weight(1f).padding(end = 4.dp)) {
                        Text(item.title, color = highlight, fontSize = 15.sp,
                            lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("${item.bpm} BPM  ·  ${item.loop.signature}",
                            color = if (playing) mint else muted, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                Box(
                    Modifier.heightIn(min = 48.dp).clip(rounded)
                        .semantics { contentDescription = "Выбрать ${item.title}" }
                        .clickable(enabled = ready, role = Role.Button) { onChoose(item) }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Выбрать", color = if (ready) accent else muted, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
