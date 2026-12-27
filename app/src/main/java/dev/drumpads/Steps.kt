package dev.drumpads

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val Paper = Color(0xFFF4F4EF)
private val Subtle = Color(0xFFADB0B5)
private val Raised = Color(0xFF24272A)
private val Ground = Color(0xFF111315)
private val Peach = Color(0xFFFF865C)

private fun trackColor(pad: Int) = when (pad) {
    0, 1, 4, 16 -> Peach
    2, 3, 9, 10, 11, 15, 22, 24 -> Color(0xFFF8CE63)
    5, 6, 7, 19, 20 -> Color(0xFF8CD4C2)
    else -> Color(0xFFACA3FA)
}

private const val StepsPerBar = 16
private const val TicksPerStep = 250_000

// Keep the recorded hits at their original times. Only the displayed cell
// is rounded, using the same wrap rule as Transport::toggleStep.
private fun stepMasks(pattern: IntArray, bars: Int): IntArray {
    val masks = IntArray(bars * StepsPerBar)
    for (event in pattern) {
        val tick = event ushr 5
        val pad = event and 31
        val step = ((tick + TicksPerStep / 2) / TicksPerStep) % masks.size
        masks[step] = masks[step] or (1 shl pad)
    }
    return masks
}

@Composable
internal fun Steps(studio: Studio) {
    val bars = studio.bars
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val bar = selected.coerceIn(0, bars - 1)
    val notes = remember(studio.pattern, bars) { stepMasks(studio.pattern, bars) }
    val head = remember(studio, bars) {
        derivedStateOf {
            val total = bars * StepsPerBar
            if (studio.playing) (studio.progress * total).toInt().coerceIn(0, total - 1) else -1
        }
    }
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 300.dp
        val typeScale = LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
        val label = minOf(100.dp * typeScale, maxWidth * 0.39f)
        val available = maxWidth - label
        // Show two beats on most phones and all four when there is room.
        val sheet = when {
            available >= 560.dp -> available
            else -> maxOf(544.dp, available * 2)
        }
        val height = if (compact) 40.dp else 48.dp
        val first = bar * StepsPerBar
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize()) {
            BarSelector(bars, bar, head, height) { selected = it }
            Row(Modifier.height(if (compact) 32.dp else 40.dp), verticalAlignment = Alignment.CenterVertically) {
                if (sheet > available) {
                    StepArrows(label, scroll, sheet / 4) { position ->
                        scope.launch { scroll.animateScrollTo(position) }
                    }
                } else {
                    Text("Пэд", Modifier.width(label).padding(start = 8.dp), color = Subtle, fontSize = 12.sp)
                }
                Row(
                    Modifier.horizontalScroll(scroll).width(sheet).fillMaxHeight()
                        .playhead(head, first, ruler = true),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(StepsPerBar) { i ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(
                                (i + 1).toString(), fontSize = 12.sp,
                                color = if (i % 4 == 0) Paper else Subtle,
                                fontWeight = if (i % 4 == 0) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(studio.count) { pad ->
                    val accent = trackColor(pad)
                    val name = names[pad]
                    Row(Modifier.height(height)) {
                        Row(
                            Modifier.width(label).fillMaxHeight().padding(end = 5.dp, top = 2.dp, bottom = 2.dp)
                                .clip(RoundedCornerShape(8.dp)).background(accent.copy(alpha = 0.10f))
                                .clickable(enabled = studio.ready, role = Role.Button, onClickLabel = "Сыграть") {
                                    studio.command(Cmd.Hit, pad)
                                }.padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp), tint = accent)
                            Text(
                                name, color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            Modifier.horizontalScroll(scroll).width(sheet).fillMaxHeight()
                                .playhead(head, first, ruler = false)
                        ) {
                            repeat(StepsPerBar) { i ->
                                val step = first + i
                                val on = (notes[step] and (1 shl pad)) != 0
                                val fill = when {
                                    on -> accent
                                    i % 4 == 0 -> Color(0xFF34383C)
                                    else -> Raised
                                }
                                Box(
                                    Modifier.weight(1f).fillMaxHeight()
                                        .semantics { contentDescription = "$name, такт ${bar + 1}, шаг ${i + 1}" }
                                        .toggleable(
                                            value = on, role = Role.Checkbox,
                                            enabled = studio.ready && (on || !studio.full)
                                        ) { add ->
                                            studio.command(Cmd.Step, pad, step.toFloat())
                                            if (add && !studio.playing && !studio.recording) {
                                                studio.command(Cmd.Hit, pad)
                                            }
                                        }
                                        .padding(start = if (i % 4 == 0) 4.dp else 2.dp, end = 2.dp,
                                            top = 2.dp, bottom = 2.dp)
                                        .background(fill, RoundedCornerShape(7.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (on) Box(Modifier.size(7.dp).background(Ground, RoundedCornerShape(50)))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Observe the advancing cursor during drawing only, independently from edits.
private fun Modifier.playhead(head: State<Int>, first: Int, ruler: Boolean) = drawWithContent {
    drawContent()
    val column = head.value - first
    if (column in 0 until StepsPerBar) {
        val width = size.width / StepsPerBar
        val height = if (ruler) 3.dp.toPx() else size.height
        drawRect(
            if (ruler) Peach else Paper.copy(alpha = 0.16f),
            Offset(width * column, size.height - height), Size(width, height)
        )
    }
}

@Composable
private fun BarSelector(bars: Int, bar: Int, head: State<Int>, height: Dp, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.CenterVertically) {
        Text("Такт", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.weight(1f).padding(horizontal = 8.dp).horizontalScroll(rememberScrollState()).selectableGroup()
        ) {
            repeat(bars) { index ->
                val active = index == bar
                Box(
                    Modifier.width(44.dp).fillMaxHeight().padding(horizontal = 2.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(9.dp)).background(if (active) Peach else Raised)
                        .semantics { contentDescription = "Такт ${index + 1}" }
                        .selectable(active, role = Role.Tab) { onSelect(index) }
                        .drawWithContent {
                            drawContent()
                            val step = head.value - index * StepsPerBar
                            if (step in 0 until StepsPerBar) {
                                drawRect(
                                    if (active) Ground else Peach,
                                    Offset(0f, size.height - 4.dp.toPx()),
                                    Size(size.width * (step + 1) / StepsPerBar, 4.dp.toPx())
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text((index + 1).toString(), color = if (active) Ground else Paper,
                        fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Text("1/16", color = Subtle, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StepArrows(label: Dp, scroll: ScrollState, beat: Dp, jump: (Int) -> Unit) {
    val stride = with(LocalDensity.current) { beat.roundToPx() }
    Row(Modifier.width(label).fillMaxHeight()) {
        for (forward in listOf(false, true)) {
            val enabled = if (forward) scroll.canScrollForward else scroll.canScrollBackward
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled, role = Role.Button) {
                        val current = scroll.value
                        val target = if (forward) (current / stride + 1) * stride
                                     else ((current - 1) / stride) * stride
                        jump(target.coerceIn(0, scroll.maxValue))
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (forward) Icons.Default.KeyboardArrowRight else Icons.Default.KeyboardArrowLeft,
                    if (forward) "К следующей доле" else "К предыдущей доле",
                    tint = if (enabled) Paper else Subtle.copy(alpha = 0.35f)
                )
            }
        }
    }
}
