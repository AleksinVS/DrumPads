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
import java.util.Locale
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
                Panel.Tempo -> LoopSettings(s, close)
                Panel.Menu -> Sheet("Текущий луп", close) {
                    Text("${hitCount(s.pattern.size)}  ·  ${s.bpm} BPM  ·  ${s.loop.bars} такт.  ·  ${s.loop.signature}", color = mint)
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
private fun NumberRow(label: String, value: Int, range: IntRange, update: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp)
        Choice("−", false, Modifier.width(46.dp).semantics { contentDescription = "Уменьшить — $label" },
            value > range.first) { update(value - 1) }
        Box(Modifier.width(58.dp), contentAlignment = Alignment.Center) {
            Text("$value", fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        Choice("+", false, Modifier.width(46.dp).semantics { contentDescription = "Увеличить — $label" },
            value < range.last) { update(value + 1) }
    }
}

private fun hitCount(n: Int) = when {
    n % 100 in 11..14 -> "$n ударов"
    n % 10 == 1 -> "$n удар"
    n % 10 in 2..4 -> "$n удара"
    else -> "$n ударов"
}

@Composable
private fun LoopSettings(s: Studio, close: () -> Unit) {
    var bpm by rememberSaveable { mutableIntStateOf(s.bpm) }
    var bars by rememberSaveable { mutableIntStateOf(s.loop.bars) }
    var top by rememberSaveable { mutableIntStateOf(s.loop.numerator) }
    var bottom by rememberSaveable { mutableIntStateOf(s.loop.denominator) }
    var click by rememberSaveable { mutableStateOf(s.click) }
    var confirm by remember { mutableStateOf(false) }
    val spec = LoopSpec(bars, top, bottom)
    val trim = spec.trimmedCount(s.pattern)
    val canApply = s.ready && (spec == s.loop || !s.recording)
    fun applyChanges() {
        if (!s.changeLoop(spec, trim)) return
        if (bpm != s.bpm) s.tempo(bpm)
        if (click != s.click) s.toggleClick()
        close()
    }
    if (confirm && trim > 0) {
        Sheet("Укоротить луп?", { confirm = false }) {
            Note("При обрезке приложение удалит ${hitCount(trim)} за новой границей лупа. Остальные удары сохранят свои позиции.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Назад", false, Modifier.weight(1f)) { confirm = false }
                Choice("Обрезать", true, Modifier.weight(1f), canApply) { applyChanges() }
            }
        }
        return
    }
    Sheet("Темп и размер", close) {
        NumberRow("Темп, BPM", bpm, 50..220) { bpm = it }
        Slider(bpm.toFloat(), { bpm = it.roundToInt() }, valueRange = 50f..220f,
            modifier = Modifier.semantics { contentDescription = "Темп в четвертях в минуту" })
        if (s.recording) {
            Note("Завершите запись, чтобы изменить число тактов и размер.")
        } else {
            NumberRow("Тактов", bars, LoopSpec.BAR_RANGE) { bars = it }
            Slider(bars.toFloat(), { bars = it.roundToInt() }, valueRange = 1f..32f, steps = 30,
                modifier = Modifier.semantics { contentDescription = "Количество тактов" })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Размер", fontWeight = FontWeight.SemiBold)
                Text(spec.signature, color = mint, fontWeight = FontWeight.Bold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((n, d) in listOf(3 to 4, 4 to 4, 6 to 8, 7 to 8)) {
                    Choice("$n/$d", top == n && bottom == d, Modifier.weight(1f)) {
                        top = n
                        bottom = d
                    }
                }
            }
            NumberRow("Долей в такте", top, LoopSpec.BEAT_RANGE) { top = it }
            Text("Длительность доли", fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (d in LoopSpec.DENOMINATORS) {
                    Choice("1/$d", bottom == d, Modifier.weight(1f)) { bottom = d }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Метроном")
            Switch(click, { click = it }, Modifier.semantics { contentDescription = "Метроном" })
        }
        val duration = String.format(Locale.forLanguageTag("ru"), "%.2f", spec.secondsAt(bpm))
        Text("${spec.bars} такт.  ·  ${spec.signature}  ·  $duration с", color = mint, fontSize = 15.sp)
        if (trim > 0) Note("При такой длине придётся удалить ${hitCount(trim)}. Потребуется подтверждение.")
        else if (spec != s.loop && s.playing) Note("При смене длины или размера воспроизведение остановится.")
        Choice("Применить", true, Modifier.fillMaxWidth(), canApply) {
            if (trim > 0) confirm = true else applyChanges()
        }
    }
}

@Composable
private fun Controls(s: Studio, wide: Boolean, tempo: () -> Unit, erase: () -> Unit) {
    val loop = s.loop
    Column(Modifier.fillMaxWidth().padding(vertical = if (wide) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (wide) 4.dp else 9.dp)) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Настроить такты и размер",
            onClick = tempo).heightIn(min = if (wide) 24.dp else 32.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.weight(1f).height(6.dp)) {
                // When individual beats no longer fit, show one segment per bar.
                val beats = loop.bars * loop.numerator
                val byBar = size.width < 5.dp.toPx() * beats
                val steps = if (byBar) loop.bars else beats
                val step = (s.progress * steps).toInt().coerceAtMost(steps - 1)
                val dx = size.width / steps
                repeat(steps) { i ->
                    val color = when {
                        s.playing && i == step -> if (s.recording) recordRed else mint
                        s.playing && i < step -> if (s.recording) recordRed.copy(alpha = .55f) else mint.copy(alpha = .5f)
                        byBar || i % loop.numerator == 0 -> Color(0xFF696E70)
                        else -> Color(0xFF36393E)
                    }
                    drawRoundRect(color, Offset(i * dx, 0f), Size(dx * .83f, size.height), CornerRadius(3f))
                }
            }
            Text(when {
                s.full -> "Лимит ударов"
                s.armed -> "Жду первый удар"
                s.recording -> "Запись"
                else -> "${loop.bars} такт.  ·  ${loop.signature}"
            }, color = if (s.recording) recordRed else ink, fontSize = 14.sp)
            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp), tint = muted)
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
