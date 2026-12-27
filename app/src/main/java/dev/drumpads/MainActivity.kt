package dev.drumpads

import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private lateinit var studio: Studio

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        studio = Studio(applicationContext)
        setContent { Workstation(studio) }
    }

    override fun onResume() { super.onResume(); studio.resume() }
    override fun onPause() { studio.pause(); super.onPause() }
    override fun onDestroy() { studio.dispose(); super.onDestroy() }
}

private val bg = Color(0xFF111315)
private val surface = Color(0xFF25282B)
private val ink = Color(0xFFF4F4EF)
private val muted = Color(0xFFB3B7BF)
private val accent = Color(0xFFFF865C)
private val recordRed = Color(0xFFFF626B)
private val mint = Color(0xFF8CD4C2)
private val rounded = RoundedCornerShape(14.dp)
private val tabs = listOf("Пэды", "Шаги", "Микшер")
private enum class Panel { Count, Kit, Tempo, Menu, Erase }

@Composable
private fun Workstation(s: Studio) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var target by rememberSaveable { mutableIntStateOf(0) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) s.loadSample(target, uri)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) s.export(uri)
    }
    BackHandler(enabled = page != 0 && panel == null) { page = 0 }
    LaunchedEffect(s.ready) {
        while (s.ready) {
            s.tick()
            delay(if (s.playing || s.recording) 16L else 40L)
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = accent, onPrimary = bg,
        surface = surface, onSurface = ink, background = bg, onBackground = ink)) {
        Surface(color = bg, contentColor = ink, modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 600.dp && maxHeight < 540.dp
                val showTitle = maxWidth >= 364.dp && (!wide || maxWidth >= 720.dp)
                val side = if (maxWidth < 360.dp || wide) 12.dp else 16.dp
                Column(Modifier.fillMaxSize().padding(horizontal = side)) {
                    Row(Modifier.fillMaxWidth().height(if (wide) 55.dp else 64.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PadIcon(Modifier.size(24.dp), true)
                        if (showTitle) {
                            Text("Drum Pads", fontSize = 20.sp, fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.7).sp, maxLines = 1)
                        }
                        Spacer(Modifier.weight(1f))
                        if (wide) Pages(page, { page = it }, Modifier.width(240.dp))
                        Chip("Набор звуков, " + kits[s.kit], { panel = Panel.Kit }) {
                            Text(kits[s.kit], fontWeight = FontWeight.Medium, fontSize = 15.sp)
                            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(19.dp))
                        }
                        Chip("Количество пэдов, ${s.count}", { panel = Panel.Count }) {
                            PadIcon(Modifier.size(16.dp), false)
                            Spacer(Modifier.width(6.dp))
                            Text(s.count.toString(), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        IconButton({ panel = Panel.Menu }, Modifier.size(36.dp)) {
                            Icon(Icons.Default.MoreVert, "Меню проекта")
                        }
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        when (page) {
                            0 -> Pads(s)
                            1 -> Steps(s)
                            else -> MixerPanel(s) {
                                target = it
                                load.launch(arrayOf("audio/*", "application/octet-stream"))
                            }
                        }
                        if (!s.ready) {
                            Column(Modifier.fillMaxSize().background(bg.copy(alpha = 0.88f)),
                                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(s.error ?: "Подготовка звука…")
                                if (s.error != null) TextButton(s::restart) { Text("Повторить") }
                            }
                        }
                    }
                    Controls(s, wide, { panel = Panel.Tempo }, { panel = Panel.Erase })
                    if (!wide) {
                        Pages(page, { page = it }, Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }

            val close = { s.saveSettings(); panel = null }
            when (panel) {
                Panel.Count -> Sheet("Количество пэдов", close) {
                    for (row in 0..4) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (col in 1..5) {
                                val value = row * 5 + col
                                Choice("$value", value == s.count, Modifier.weight(1f)) { s.resize(value); close() }
                            }
                        }
                    }
                    if (s.pattern.isNotEmpty()) Note("Скрытые пэды продолжат звучать в записанном лупе.")
                }
                Panel.Kit -> Sheet("Набор звуков", close) {
                    val info = listOf("Чистые ударные", "Электронный звук", "Мягкий винтажный звук")
                    kits.forEachIndexed { index, name ->
                        Choice("$name  ·  ${info[index]}", s.kit == index, Modifier.fillMaxWidth()) {
                            s.chooseKit(index)
                            close()
                        }
                    }
                    if (s.custom.isNotEmpty()) Note("Собственные сэмплы остаются на своих пэдах при смене набора.")
                }
                Panel.Tempo -> Sheet("Темп и длина лупа", close) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Choice("−", false, Modifier.width(52.dp)) { s.tempo(s.bpm - 1) }
                        Text("${s.bpm} BPM", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Choice("+", false, Modifier.width(52.dp)) { s.tempo(s.bpm + 1) }
                    }
                    Slider(s.bpm.toFloat(), { s.tempo(it.roundToInt()) }, valueRange = 50f..220f)
                    Text("Такты  ·  4/4", color = muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (value in listOf(1, 2, 4, 8)) {
                            Choice("$value", s.bars == value, Modifier.weight(1f),
                                s.pattern.isEmpty() && !s.recording) { s.length(value) }
                        }
                    }
                    if (s.pattern.isNotEmpty() || s.recording) Note("Длину можно менять до записи первого удара или после очистки лупа.")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Метроном")
                        Switch(s.click, { s.toggleClick() })
                    }
                }
                Panel.Menu -> Sheet("Текущий луп", close) {
                    Text("${s.pattern.size} ударов  ·  ${s.bpm} BPM  ·  ${s.bars} такт.  ·  4/4", color = mint)
                    Choice("Сохранить WAV", false, Modifier.fillMaxWidth(), s.pattern.isNotEmpty() && s.ready) {
                        close()
                        export.launch("DrumPads-${kits[s.kit]}-${s.bpm}.wav")
                    }
                    Choice("Очистить луп", false, Modifier.fillMaxWidth(), s.pattern.isNotEmpty()) { panel = Panel.Erase }
                    Note("Нажмите запись и сыграйте первый удар. Через один круг луп начнёт повторяться. Нажмите запись снова, чтобы наложить партию.")
                    HorizontalLine()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("MIDI-вход", fontWeight = FontWeight.SemiBold)
                        Switch(s.midiEnabled, s::enableMidi)
                    }
                    if (s.midiEnabled) Note(s.midiStatus + " · Ноты 36–60, пэды 1–25")
                    HorizontalLine()
                    Text("Аудиовыход", fontWeight = FontWeight.SemiBold)
                    Note("Oboe  ·  ${s.sampleRate} Гц  ·  буфер ${s.bufferFrames} кадров")
                    Note(if (s.fast) "Режим низкой задержки активен" else "Стандартный режим вывода")
                    Note("Для игры вживую лучше использовать динамик или проводные наушники. Bluetooth может добавить задержку.")
                }
                Panel.Erase -> Sheet("Очистить луп?", close) {
                    Note("Все записанные удары будут удалены. Сэмплы и настройки микшера сохранятся.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Choice("Отмена", false, Modifier.weight(1f), action = close)
                        Choice("Очистить", true, Modifier.weight(1f)) { s.command(Cmd.Clear); close() }
                    }
                }
                null -> Unit
            }
        }
    }
}

@Composable
private fun Pads(s: Studio) {
    DisposableEffect(s) { onDispose { s.flash = null } }
    val custom = s.custom
    val labels = remember(custom) { names.mapIndexed { i, name -> if (i in custom) "WAV ${i+1}" else name } }
    AndroidView(factory = { context ->
        PadGrid(context).apply {
            onHit = { s.command(Cmd.Hit, it) }
            s.flash = ::flash
        }
    }, modifier = Modifier.fillMaxSize(), update = {
        it.count = s.count
        if (it.labels !== labels) it.labels = labels
        it.isEnabled = s.ready
    })
}

@Composable
private fun PadIcon(modifier: Modifier, color: Boolean) {
    Canvas(modifier) {
        val palette = listOf(accent, Color(0xFFF8CE63), mint, Color(0xFFACA3FA))
        val side = size.width * 0.435f
        repeat(4) {
            val x = it % 2 * (size.width - side)
            val y = it / 2 * (size.height - side)
            drawRoundRect(if (color) palette[it] else ink, Offset(x,y), Size(side,side), CornerRadius(side * .24f))
        }
    }
}

@Composable
private fun Chip(label: String, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.height(40.dp).clip(rounded).background(surface)
        .semantics { contentDescription = label }.clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
private fun Pages(page: Int, update: (Int) -> Unit, modifier: Modifier) {
    Row(modifier.clip(rounded).background(surface).padding(4.dp)) {
        tabs.forEachIndexed { i, label ->
            val active = page == i
            Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(11.dp))
                .background(if (active) Color(0xFF44484B) else Color.Transparent)
                .semantics { selected = active }.clickable(role = Role.Tab) { update(i) },
                contentAlignment = Alignment.Center) {
                Text(label, color = if (active) ink else muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun Controls(s: Studio, wide: Boolean, tempo: () -> Unit, erase: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = if (wide) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (wide) 4.dp else 9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Canvas(Modifier.weight(1f).height(6.dp)) {
                val steps = s.bars * 4
                val step = (s.progress * steps).toInt()
                val dx = size.width / steps
                repeat(steps) { i ->
                    val color = when {
                        s.playing && i == step -> if (s.recording) recordRed else mint
                        s.playing && i < step -> if (s.recording) recordRed.copy(alpha = .55f) else mint.copy(alpha = .5f)
                        i % 4 == 0 -> Color(0xFF696E70)
                        else -> Color(0xFF36393E)
                    }
                    drawRoundRect(color, Offset(i * dx, 0f), Size(dx * .83f, size.height), CornerRadius(3f))
                }
            }
            Text(when {
                s.full -> "Лимит ударов"
                s.armed -> "Жду первый удар"
                s.recording -> "Запись"
                else -> "${s.bars} такт.  ·  4/4"
            }, color = if (s.recording) recordRed else muted, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.height(48.dp).clip(rounded).background(surface).clickable(onClick = tempo)
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.bpm.toString(), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(" BPM", fontSize = 12.sp, color = muted)
            }
            IconButton({ s.toggleClick() }, Modifier.semantics { selected = s.click }) {
                val tint = if (s.click) accent else muted
                Canvas(Modifier.size(25.dp).semantics { contentDescription = "Метроном" }) {
                    val w = size.width
                    val path = Path().apply {
                        moveTo(w*.14f,w*.87f); lineTo(w*.35f,w*.13f)
                        lineTo(w*.57f,w*.13f); lineTo(w*.78f,w*.87f); close()
                    }
                    drawPath(path, tint, style = Stroke(1.8.dp.toPx(), join = StrokeJoin.Round))
                    drawLine(tint, Offset(.42f*w,.74f*w), Offset(.89f*w,.21f*w), 2.dp.toPx(), StrokeCap.Round)
                    drawCircle(tint, .09f*w, Offset(.75f*w,.36f*w))
                }
            }
            IconButton({ s.command(Cmd.Record) }, Modifier.size(48.dp).background(surface, CircleShape),
                enabled = s.ready && (!s.full || s.recording)) {
                Canvas(Modifier.size(24.dp).semantics { contentDescription = if (s.recording) "Завершить запись" else "Запись" }) {
                    if (s.recording) drawRoundRect(recordRed, cornerRadius = CornerRadius(6f))
                    else drawCircle(recordRed, size.width * 0.44f)
                }
            }
            val stop = s.playing || s.armed
            IconButton({ s.command(if (stop) Cmd.Stop else Cmd.Play) },
                Modifier.width(if (wide) 112.dp else 68.dp).height(48.dp).background(mint, rounded), enabled = s.ready) {
                if (stop) Box(Modifier.size(19.dp).background(bg, RoundedCornerShape(3.dp))
                    .semantics { contentDescription = "Стоп" })
                else Icon(Icons.Default.PlayArrow, "Воспроизвести", Modifier.size(32.dp), tint = bg)
            }
            IconButton(erase, enabled = s.ready && s.pattern.isNotEmpty()) {
                Icon(Icons.Default.Delete, "Очистить луп")
            }
        }
    }
}

@Composable
private fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xFF1B1E20))
            .verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                IconButton(close) { Icon(Icons.Default.Close, "Закрыть") }
            }
            content()
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, color = muted, fontSize = 14.sp, lineHeight = 20.sp)

@Composable
private fun HorizontalLine() = Divider(Modifier.padding(vertical = 6.dp), color = Color(0xFF404449))

@Composable
private fun Choice(text: String, active: Boolean, modifier: Modifier, enabled: Boolean = true, action: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).clip(rounded).background(if (active) accent else Color(0xFF303336))
        .semantics { selected = active }.clickable(enabled = enabled, role = Role.Button, onClick = action)
        .padding(vertical = 10.dp, horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (active) bg else if (enabled) ink else muted.copy(alpha = .6f),
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MixerPanel(s: Studio, load: (Int) -> Unit) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val pad = selected.coerceAtMost(s.count - 1)
    val level = s.levels[pad]
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) {
                Choice("${pad + 1}   ${names[pad]}   ▾", false, Modifier.fillMaxWidth()) { expanded = true }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    for (i in 0 until s.count) {
                        DropdownMenuItem(text = { Text("${i+1}   ${names[i]}" + if (i in s.custom) " · WAV" else "") },
                            onClick = { selected = i; expanded = false })
                    }
                }
            }
            Choice("Слушать", true, Modifier.width(110.dp)) { s.command(Cmd.Hit, pad) }
        }
        HorizontalLine()
        Fader("Громкость", "${(level.gain*100).roundToInt()} %", level.gain, 0f..2f) {
            s.mix(pad, level.copy(gain = it))
        }
        val pan = (level.pan * 100).roundToInt()
        Fader("Панорама", when { pan == 0 -> "Центр"; pan < 0 -> "Л ${-pan}"; else -> "П $pan" },
            level.pan, -1f..1f) { s.mix(pad, level.copy(pan = it)) }
        Fader("Высота в полутонах", level.pitch.roundToInt().toString(), level.pitch, -24f..24f) {
            s.mix(pad, level.copy(pitch = it.roundToInt().toFloat()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("Сбросить", false, Modifier.weight(1f)) { s.mix(pad, Level()) }
            Choice("Выбрать WAV", false, Modifier.weight(1.3f)) { load(pad) }
        }
        if (pad in s.custom) TextButton({ s.loadSample(pad, null) }) { Text("Вернуть встроенный звук") }
        Note("WAV до 8 секунд. Свой звук заменит этот пэд во всех трёх наборах.")
    }
}

@Composable
private fun Fader(name: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, update: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = accent)
    }
    Slider(current, update, valueRange = range, modifier = Modifier.semantics { contentDescription = name })
}
