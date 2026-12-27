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

// Keep the recorded hits at their original times. Only the displayed cell
// is rounded, using the same wrap rule as Transport::toggleStep.
internal fun stepMasks(pattern: LongArray, loop: LoopSpec): IntArray {
    val masks = IntArray(loop.totalSteps)
    val ticks = LoopSpec.TICKS_PER_STEP
    for (event in pattern) {
        val tick = event ushr 5
        // A snapshot from before a loop resize can still be in flight.
        if (tick >= loop.ticks) continue
        val pad = event.toInt() and 31
        val step = (((tick + ticks / 2) / ticks) % masks.size).toInt()
        masks[step] = masks[step] or (1 shl pad)
    }
    return masks
}

@Composable
internal fun Steps(studio: Studio) {
    val loop = studio.loop
    // Both horizontal scrollers and the bar selection belong to this meter.
    key(loop) { Sequencer(studio, loop) }
}

@Composable
private fun Sequencer(studio: Studio, loop: LoopSpec) {
    val steps = loop.stepsPerBar
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val bar = selected.coerceIn(0, loop.bars - 1)
    val notes = remember(studio.pattern, loop) { stepMasks(studio.pattern, loop) }
    // Keep an imported or recorded part editable even on a small pad layout.
    val rows = remember(studio.count, notes) {
        val used = notes.fold(0) { all, mask -> all or mask }
        names.indices.filter { it < studio.count || used and (1 shl it) != 0 }
    }
    val head = remember(studio, loop) {
        derivedStateOf {
            val total = loop.totalSteps
            if (studio.playing) (studio.progress * total).toInt().coerceIn(0, total - 1) else -1
        }
    }
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 300.dp
        val typeScale = LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
        val label = minOf(100.dp * typeScale, maxWidth * 0.39f)
        val available = maxWidth - label
        // Fit complete beats where possible. A narrow screen can show part
        // of a half-note beat, but arrows must never skip unseen cells.
        val capacity = (available / (34.dp * typeScale)).toInt().coerceAtLeast(1)
        val stride = minOf(loop.stepsPerBeat, capacity)
        val visible = minOf(steps, capacity / stride * stride)
        val sheet = if (visible == steps) available else available * steps / visible
        val height = if (compact) 40.dp else 48.dp
        val first = bar * steps
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize()) {
            BarSelector(loop, bar, head, height) { selected = it }
            Row(Modifier.height(if (compact) 32.dp else 40.dp), verticalAlignment = Alignment.CenterVertically) {
                if (visible < steps) {
                    StepArrows(label, scroll, sheet * stride / steps) { position ->
                        scope.launch { scroll.animateScrollTo(position) }
                    }
                } else {
                    Text("Пэд", Modifier.width(label).padding(start = 8.dp), color = Subtle, fontSize = 12.sp)
                }
                Row(
                    Modifier.horizontalScroll(scroll).width(sheet).fillMaxHeight()
                        .playhead(head, first, steps, ruler = true),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(steps) { i ->
                        val beat = i % loop.stepsPerBeat == 0
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(
                                (i + 1).toString(), fontSize = 12.sp,
                                color = if (beat) Paper else Subtle,
                                fontWeight = if (beat) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(rows.size, key = { rows[it] }) { row ->
                    val pad = rows[row]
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
                                .playhead(head, first, steps, ruler = false)
                        ) {
                            repeat(steps) { i ->
                                val step = first + i
                                val beat = i % loop.stepsPerBeat == 0
                                val on = (notes[step] and (1 shl pad)) != 0
                                val fill = when {
                                    on -> accent
                                    beat -> Color(0xFF34383C)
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
                                        .padding(start = if (beat) 4.dp else 2.dp, end = 2.dp,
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
private fun Modifier.playhead(head: State<Int>, first: Int, steps: Int, ruler: Boolean) = drawWithContent {
    drawContent()
    val column = head.value - first
    if (column in 0 until steps) {
        val width = size.width / steps
        val height = if (ruler) 3.dp.toPx() else size.height
        drawRect(
            if (ruler) Peach else Paper.copy(alpha = 0.16f),
            Offset(width * column, size.height - height), Size(width, height)
        )
    }
}

@Composable
private fun BarSelector(loop: LoopSpec, bar: Int, head: State<Int>, height: Dp, onSelect: (Int) -> Unit) {
    val steps = loop.stepsPerBar
    Row(Modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.CenterVertically) {
        Text("Такт ${bar + 1}/${loop.bars}", color = Paper, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(
            Modifier.weight(1f).padding(horizontal = 8.dp).horizontalScroll(rememberScrollState()).selectableGroup()
        ) {
            repeat(loop.bars) { index ->
                val active = index == bar
                Box(
                    Modifier.width(44.dp).fillMaxHeight().padding(horizontal = 2.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(9.dp)).background(if (active) Peach else Raised)
                        .semantics { contentDescription = "Такт ${index + 1}" }
                        .selectable(active, role = Role.Tab) { onSelect(index) }
                        .drawWithContent {
                            drawContent()
                            val step = head.value - index * steps
                            if (step in 0 until steps) {
                                drawRect(
                                    if (active) Ground else Peach,
                                    Offset(0f, size.height - 4.dp.toPx()),
                                    Size(size.width * (step + 1) / steps, 4.dp.toPx())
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
        Text("Шаг 1/16", color = Subtle, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun StepArrows(label: Dp, scroll: ScrollState, beat: Dp, jump: (Int) -> Unit) {
    val stride = with(LocalDensity.current) { beat.roundToPx().coerceAtLeast(1) }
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
