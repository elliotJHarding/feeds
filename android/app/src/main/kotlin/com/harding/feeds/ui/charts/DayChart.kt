package com.harding.feeds.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.harding.feeds.ui.dayLabel
import com.harding.feeds.ui.dayNapColor
import com.harding.feeds.ui.formatHoursMinutes
import com.harding.feeds.ui.napColor
import java.time.Duration
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * The 1d view: one day's naps and wake windows against the usual day, one page per day, opening
 * on today.
 *
 * Time runs down the screen, because a phone is tall. Two lanes share that one scale. The usual
 * day is grey and the day itself is in colour, so a nap that is early, late, short or long shows
 * as a shift in position before any number is read. The labels beside the lanes then say how much.
 *
 * Every element here answers one of three questions: when does he usually nap, how does each nap
 * and wake window compare, and how does the day's average compare. Anything that answered none of
 * them, or repeated what a bar already shows, was taken out.
 *
 * The comparison words are neutral and wear text colour, never red or green. A longer nap is not
 * a better nap, and the chart does not say that it is.
 */
@Composable
fun DayPages(state: DayViews, modifier: Modifier = Modifier) {
    val days = state.days
    if (days.isEmpty()) return

    val pager = rememberPagerState(initialPage = days.lastIndex) { days.size }
    val scope = rememberCoroutineScope()
    val page = pager.currentPage.coerceIn(days.indices)
    fun goTo(target: Int): (() -> Unit)? =
        if (target in days.indices) ({ scope.launch { pager.animateScrollToPage(target) } }) else null

    Column(modifier) {
        DayNavigator(
            label = dayLabel(days[page].day.date, today = days.last().day.date),
            onPrevious = goTo(page - 1),
            onNext = goTo(page + 1),
        )
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { index ->
            DayPage(days[index], state.axis)
        }
    }
}

/** Which day this is. A swipe also changes day, but a swipe is not visible, and arrows are. */
@Composable
private fun DayNavigator(label: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous day")
        }
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        IconButton(onClick = { onNext?.invoke() }, enabled = onNext != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next day")
        }
    }
}

@Composable
private fun DayPage(view: DayView, axis: Span) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        StatsRow(view)
        if (view.usual == null) {
            Text(
                "Too few days logged in the last two weeks for a usual day.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        DayChart(view, axis, Modifier.weight(1f).fillMaxWidth().padding(bottom = 16.dp))
    }
}

/**
 * The day's averages over the usual ones, which is the question the chart cannot answer at a
 * glance. Day sleep stays with them: it is the one total a parent quotes, and summing bars by eye
 * does not give it. The nap count does not: the bars already show it.
 */
@Composable
private fun StatsRow(view: DayView) {
    val day = view.stats
    val usual = view.usualStats
    // On today both sides stop at now, and the tile says so, so a morning never reads as a short day.
    val prefix = if (view.now != null) "usual by now" else "usual"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatTile("Day sleep", hm(day.slept), usual?.slept?.let { "$prefix ${hm(it)}" }, Modifier.weight(1f))
        StatTile("Avg nap", day.meanNap?.let(::hm) ?: "-", usual?.meanNap?.let { "$prefix ${hm(it)}" }, Modifier.weight(1f))
        StatTile("Avg awake", day.meanAwake?.let(::hm) ?: "-", usual?.meanAwake?.let { "$prefix ${hm(it)}" }, Modifier.weight(1f))
    }
}

@Composable
private fun StatTile(label: String, value: String, usual: String?, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
        Text(usual.orEmpty(), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1)
    }
}

/** A label beside the lanes, centred on [minute] where it fits. */
private data class ChartLabel(val minute: Int, val text: String, val strong: Boolean)

@Composable
private fun DayChart(view: DayView, axis: Span, modifier: Modifier = Modifier) {
    val textMeasurer = rememberTextMeasurer()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val hourStyle = MaterialTheme.typography.labelSmall.copy(color = muted)
    val strongStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val weakStyle = MaterialTheme.typography.labelSmall.copy(color = muted)
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val usualColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val dayColor = dayNapColor
    val nightColor = napColor
    val nowColor = MaterialTheme.colorScheme.primary
    val leader = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
    val labels = remember(view) { chartLabels(view) }

    Canvas(modifier) {
        val lanes = Lanes(axis, size.height, density = this)

        // The grey lane is named where it starts. The coloured lane needs no name: yellow and
        // purple mean day nap and night everywhere in the app.
        val heading = textMeasurer.measure("usual", hourStyle)
        drawText(heading, topLeft = Offset(lanes.usualX + (lanes.usualWidth - heading.size.width) / 2f, 0f))

        // A line every hour, a label every two: enough to read a time without a column of numbers.
        for (hour in (axis.start + 59) / 60..axis.end / 60) {
            val y = lanes.y(hour * 60)
            drawLine(grid, Offset(lanes.usualX, y), Offset(size.width, y), strokeWidth = 1f)
            if (hour % 2 != 0) continue
            val text = textMeasurer.measure("%02d".format(hour % 24), hourStyle)
            drawText(text, topLeft = Offset(lanes.usualX - text.size.width - 8.dp.toPx(), y - text.size.height / 2f))
        }

        // The usual day, in grey: when he usually wakes, naps and goes to bed.
        view.usual?.let { usual ->
            usual.woke?.let { drawSleep(lanes, lanes.usualX, lanes.usualWidth, axis.start, it, usualColor, squareTop = true) }
            usual.bed?.let { drawSleep(lanes, lanes.usualX, lanes.usualWidth, it, axis.end, usualColor, squareBottom = true) }
            usual.naps.forEach { drawSleep(lanes, lanes.usualX, lanes.usualWidth, it.span.start, it.span.end, usualColor) }
        }

        // The day, in colour: night sleep at the two ends, the day naps between.
        view.day.woke?.let { drawSleep(lanes, lanes.dayX, lanes.dayWidth, axis.start, it, nightColor, squareTop = true) }
        view.day.bed?.let { drawSleep(lanes, lanes.dayX, lanes.dayWidth, it, axis.end, nightColor, squareBottom = true) }
        view.naps.forEach { drawSleep(lanes, lanes.dayX, lanes.dayWidth, it.span.start, it.span.end, dayColor) }

        // Where today stops. Below it the grey lane shows what usually comes next.
        view.now?.takeIf { it in axis.start..axis.end }?.let { now ->
            val y = lanes.y(now)
            drawLine(nowColor, Offset(lanes.usualX, y), Offset(lanes.dayX + lanes.dayWidth, y), strokeWidth = 2.dp.toPx())
        }

        drawLabels(lanes, labels, textMeasurer, strongStyle, weakStyle, leader)
    }
}

/** The chart's columns, and the one vertical scale both lanes share. */
private class Lanes(val axis: Span, height: Float, density: Density) {
    val usualX = with(density) { 36.dp.toPx() }
    val usualWidth = with(density) { 24.dp.toPx() }
    val dayX = usualX + usualWidth + with(density) { 6.dp.toPx() }
    val dayWidth = with(density) { 32.dp.toPx() }
    val labelX = dayX + dayWidth + with(density) { 14.dp.toPx() }
    val corner = with(density) { 4.dp.toPx() }
    val minHeight = with(density) { 3.dp.toPx() }

    /** Room for the lane heading above the first hour. */
    val top = with(density) { 24.dp.toPx() }
    private val bottom = height - with(density) { 8.dp.toPx() }

    fun y(minute: Int): Float =
        top + (bottom - top) * (minute.coerceIn(axis.start, axis.end) - axis.start) / axis.length.toFloat()
}

/**
 * One stretch of sleep in a lane. Rounded at a data end, square where the night runs off the
 * chart, so a cut-off night does not read as one that ended there.
 */
private fun DrawScope.drawSleep(
    lanes: Lanes,
    x: Float,
    width: Float,
    from: Int,
    to: Int,
    color: Color,
    squareTop: Boolean = false,
    squareBottom: Boolean = false,
) {
    if (to <= lanes.axis.start || from >= lanes.axis.end) return
    val y0 = lanes.y(from)
    val y1 = maxOf(lanes.y(to), y0 + lanes.minHeight)
    drawRoundRect(color, Offset(x, y0), Size(width, y1 - y0), CornerRadius(lanes.corner))
    val square = minOf(lanes.corner, (y1 - y0) / 2f)
    if (squareTop) drawRect(color, Offset(x, y0), Size(width, square))
    if (squareBottom) drawRect(color, Offset(x, y1 - square), Size(width, square))
}

private fun DrawScope.drawLabels(
    lanes: Lanes,
    labels: List<ChartLabel>,
    textMeasurer: TextMeasurer,
    strongStyle: TextStyle,
    weakStyle: TextStyle,
    leader: Color,
) {
    val maxWidth = (size.width - lanes.labelX).toInt().coerceAtLeast(0)
    val measured = labels.map { label ->
        textMeasurer.measure(
            label.text,
            if (label.strong) strongStyle else weakStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxWidth),
        )
    }
    val wanted = labels.map { lanes.y(it.minute) }
    val tops = spreadLabels(
        centres = wanted,
        heights = measured.map { it.size.height.toFloat() },
        gap = 4.dp.toPx(),
        top = lanes.top,
        bottom = size.height,
    )
    measured.forEachIndexed { i, text ->
        val centre = tops[i] + text.size.height / 2f
        // A label pushed off its place gets a hairline back to it, so it still points at its mark.
        if (abs(centre - wanted[i]) > 2.dp.toPx()) {
            drawLine(
                leader,
                Offset(lanes.dayX + lanes.dayWidth + 2.dp.toPx(), wanted[i]),
                Offset(lanes.labelX - 2.dp.toPx(), centre),
                strokeWidth = 1f,
            )
        }
        drawText(text, topLeft = Offset(lanes.labelX, tops[i]))
    }
}

/**
 * The top of each label, as near its centre as it can be without two labels overlapping or one
 * leaving [top]..[bottom]. The result is in the order given.
 *
 * Labels go down the chart first and push the next one down. If the last then runs off the
 * bottom, they push back up. Two short naps close together are where this matters.
 */
internal fun spreadLabels(centres: List<Float>, heights: List<Float>, gap: Float, top: Float, bottom: Float): List<Float> {
    val order = centres.indices.sortedBy { centres[it] }
    val tops = FloatArray(centres.size)
    var floor = top
    order.forEach { i ->
        tops[i] = maxOf(centres[i] - heights[i] / 2f, floor)
        floor = tops[i] + heights[i] + gap
    }
    var ceiling = bottom
    order.reversed().forEach { i ->
        tops[i] = minOf(tops[i], ceiling - heights[i]).coerceAtLeast(top)
        ceiling = tops[i] - gap
    }
    return tops.toList()
}

/** One label per nap and per wake window: the two comparisons a parent asked for, and no others. */
private fun chartLabels(view: DayView): List<ChartLabel> = buildList {
    view.naps.forEach { nap ->
        val length = hm(nap.span.length)
        val text = when {
            nap.inProgress -> "napping · $length so far"
            nap.usual != null -> length + versus(nap.span.length, nap.usual.length)
            view.usual != null -> "$length · extra"
            else -> length
        }
        add(ChartLabel((nap.span.start + nap.span.end) / 2, text, strong = true))
    }
    view.wakes.forEach { wake ->
        val length = hm(wake.span.length)
        val text = when {
            wake.open -> "awake $length so far" + wake.usual?.let { " · usually ${hm(it)}" }.orEmpty()
            wake.usual != null -> "awake $length" + versus(wake.span.length, wake.usual)
            else -> "awake $length"
        }
        add(ChartLabel((wake.span.start + wake.span.end) / 2, text, strong = false))
    }
}

/** Closer than this to the usual says nothing: a five-minute difference is logging noise. */
private const val SAME_MINUTES = 5

/**
 * " · 11m shorter", or nothing when it is about the usual length. Nothing is enough: a label with
 * no comparison is either about usual or beside a nap marked "extra", which says why.
 */
private fun versus(actual: Int, usual: Int): String {
    val difference = actual - usual
    return when {
        abs(difference) < SAME_MINUTES -> ""
        difference > 0 -> " · ${hm(difference)} longer"
        else -> " · ${hm(-difference)} shorter"
    }
}

private fun hm(minutes: Int): String = formatHoursMinutes(Duration.ofMinutes(minutes.toLong()))
