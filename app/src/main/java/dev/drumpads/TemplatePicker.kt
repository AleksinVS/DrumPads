package dev.drumpads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val byStyle = beatTemplates.groupBy { it.style }

@Composable
internal fun TemplatePicker(
    preview: BeatTemplate?,
    ready: Boolean,
    onListen: (BeatTemplate?) -> Unit,
    onChoose: (BeatTemplate) -> Unit,
    close: () -> Unit
) {
    var style by rememberSaveable {
        mutableStateOf(preview?.style?.takeIf { it in byStyle } ?: byStyle.keys.first())
    }
    val changeStyle: (String) -> Unit = { newStyle ->
        if (style != newStyle) {
            if (preview != null) onListen(null)
            style = newStyle
        }
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.padding(12.dp), contentAlignment = Alignment.Center) {
            val wide = maxWidth >= 600.dp && maxHeight < 540.dp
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
                        StyleGrid(style, changeStyle, Modifier.weight(.46f).verticalScroll(rememberScrollState()))
                        TemplateList(style, preview, ready, onListen, onChoose,
                            Modifier.weight(.54f).verticalScroll(rememberScrollState()))
                    }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        StyleGrid(style, changeStyle, Modifier.fillMaxWidth())
                        Spacer(Modifier.height(14.dp))
                        TemplateList(style, preview, ready, onListen, onChoose, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleGrid(style: String, onStyle: (String) -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val columns = if (maxWidth < 264.dp) 2 else 3
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            byStyle.keys.chunked(columns).forEach { genres ->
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
