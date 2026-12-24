package app.kharcha

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.kharcha.core.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun fmt(p: String) = DateTimeFormatter.ofPattern(p, Locale.ENGLISH)
private val monthOnly = fmt("MMMM"); private val monthYear = fmt("MMMM yyyy"); private val dayMonth = fmt("d MMM")
fun YearMonth.label(): String = format(if (year == YearMonth.now(IST).year) monthOnly else monthYear)

private class HomeData(val now: Summary, val before: Summary, val last: Summary, val current: Boolean, val any: Boolean, val latest: List<Entry>, val aside: List<Actual.Line>)

@Composable
fun HomeScreen(month: YearMonth, onMonth: (YearMonth) -> Unit, onLabel: () -> Unit, onReview: () -> Unit, onSettings: () -> Unit, onOpen: (Filter) -> Unit, onCard: (String) -> Unit, onEdit: (Entry) -> Unit) {
    val c = LocalContext.current
    val today = LocalDate.now(IST)
    val d = live(month) { s ->
        val prev = month.minusMonths(1)
        val current = month == YearMonth.from(today)
        val dayOf = { t: Long -> t.date().dayOfMonth }
        val now = s.entries(month.start(), month.plusMonths(1).start()); val old = s.entries(prev.start(), month.start())
        // Part-way through a month, compare with the same days of last month.
        val upTo = if (current) old.filter { dayOf(it.parsed.time) <= today.dayOfMonth } else old
        HomeData(Summary.of(now, dayOf), Summary.of(upTo, dayOf), Summary.of(old, dayOf), current, s.oldest() != null, now.take(4),
            Actual.of(now).let { a -> a.out.less + a.into.less.filter { it.name == "Paid back to you" || it.name == "Money returned" } })
    } ?: return
    // Slower to work out, so the page does not wait for it.
    val todo = live { s -> val e = s.entries(); val q = LabelQueue.of(e); Doubts.of(e, s.settled()).size to q.payees.size + s.unclear().size + (if (q.small.isEmpty()) 0 else 1) }
    val toCheck = todo?.first ?: 0; val toLabel = todo?.second ?: 0
    val s = d.now
    var all by remember { mutableStateOf(false) }
    var behind by remember { mutableStateOf<Actual.Line?>(null) }
    behind?.let { l -> PaymentsBehind(l.name, "${countOf(l.entries.size)}, ${money(l.amount, decimals = false)}. Tap one to see its text or email.", l.entries, onEdit) { behind = null } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 150.dp)) {
        item {
            Row(Modifier.statusBarsPadding().padding(top = 10.dp, bottom = 14.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Kharcha", Modifier.weight(1f).semantics { heading() }, style = Type.screen)
                RoundButton(R.drawable.i_settings_2, "Settings", onClick = onSettings)
            }
        }
        item { Hero(d, month, today, onMonth) }

        val problem = captureProblem(c)
        if (problem != null) item { Nudge(R.drawable.i_shield_check, problem, "Fix", onSettings) }
        item { ImportProgress() }
        if (toCheck > 0) item { Nudge(R.drawable.i_sparkles, if (toCheck == 1) "1 payment to check with you" else "$toCheck things to check with you", "Check", onReview) }
        if (toLabel > 0) item { Nudge(R.drawable.i_tag, if (toLabel == 1) "1 quick label to pick" else "$toLabel quick labels to pick", "Start", onLabel) }

        if (!d.any) {
            item { Text("No payments yet. They show up here on their own after your next payment, or as soon as past messages have been read.", Modifier.padding(horizontal = 6.dp, vertical = 24.dp), color = pal.soft) }
            return@LazyColumn
        }

        if (s.byCategory.any { it.second > 0 }) {
            val cats = s.byCategory.filter { it.second > 0 }
            val total = cats.sumOf { it.second }
            item { Heading("Where it went") }
            item {
                Panel {
                    ShareBar(cats, total)
                    cats.take(if (all) cats.size else 5).forEach { (name, v) -> CategoryRow(name, v, total) { onOpen(Filter(category = name)) } }
                    if (cats.size > 5) Text(if (all) "Show less" else "Show ${cats.size - 5} more", Modifier.fillMaxWidth().clickable { all = !all }.padding(horizontal = 20.dp, vertical = 14.dp), style = Type.label, color = pal.accent)
                }
            }
        }

        if (s.byAccount.isNotEmpty()) {
            item { Heading("Paid from", "All cards") { onCard("") } }
            item {
                LazyRow(Modifier.layout { m, cst -> val w = cst.maxWidth + 36.dp.roundToPx(); val p = m.measure(cst.copy(minWidth = w, maxWidth = w)); layout(cst.maxWidth, p.height) { p.place(-18.dp.roundToPx(), 0) } },
                    contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(s.byAccount.size) { i -> val (name, v) = s.byAccount[i]; AccountCard(name, v, i == 0) { onCard(name) } }
                }
            }
        }

        if (d.latest.isNotEmpty()) {
            item { Heading("Latest", "See all") { onOpen(Filter()) } }
            item { Panel { d.latest.forEach { EntryRow(it, true) { onEdit(it) } } } }
        }

        val aside = d.aside
        if (aside.isNotEmpty() || s.foreign.isNotEmpty()) {
            item { Heading("Not in the total") }
            item {
                Panel {
                    aside.forEach { l -> Plain(l.name, money(l.amount, decimals = false)) { behind = l } }
                    s.foreign.forEach { e -> Plain("${title(e)}. Tap to add the ₹ amount", money(e.parsed.amountPaise, e.parsed.currency)) { onEdit(e) } }
                }
            }
        }
    }
}

// ---------- hero ----------

@Composable
private fun Hero(d: HomeData, month: YearMonth, today: LocalDate, onMonth: (YearMonth) -> Unit) {
    val p = pal
    val shown = remember(month) { Animatable(0f) }
    LaunchedEffect(d.now.spent, month) { shown.animateTo(d.now.spent / 100f, tween(650, easing = FastOutSlowInEasing)) }
    var drag by remember { mutableFloatStateOf(0f) }
    val latest = YearMonth.now(IST)
    var picked by remember(month) { mutableStateOf<Int?>(null) }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).satin(p)
            .pointerInput(month) {
                detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                    if (drag > 90.dp.toPx()) onMonth(month.minusMonths(1)) else if (drag < -90.dp.toPx() && month < latest) onMonth(month.plusMonths(1))
                }) { _, x -> drag += x }
            }.padding(top = 14.dp, bottom = 18.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.i_chevron_left, "Previous month", back = Color.Transparent) { onMonth(month.minusMonths(1)) }
            Text(month.label(), Modifier.weight(1f), style = Type.strong, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            RoundButton(R.drawable.i_chevron_right, "Next month", enabled = month < latest, back = Color.Transparent) { onMonth(month.plusMonths(1)) }
        }
        Column(Modifier.padding(horizontal = 24.dp).padding(top = 10.dp)) {
            Text("Spent", style = Type.small, color = p.ink.copy(alpha = 0.78f))
            val exact = shown.value.toLong() * 100
            Text(money(if (shown.isRunning) exact else d.now.spent, decimals = false), Modifier.semantics { contentDescription = "${money(d.now.spent, decimals = false)} spent" }, style = Type.hero.let { if (d.now.spent >= 10_00_000_00L) it.copy(fontSize = 42.sp) else it }, maxLines = 1)
            val diff = d.now.spent - d.before.spent
            val prev = month.minusMonths(1).format(monthOnly)
            val line = picked?.let { "${month.atDay(it).format(dayMonth)}: ${money(d.now.byDay[it] ?: 0, decimals = false)}" }
                ?: if (d.before.spent <= 0) "" else if (diff == 0L) "Same as $prev" else "${money(kotlin.math.abs(diff), decimals = false)} ${if (diff > 0) "more" else "less"} than ${if (d.current) "$prev by now" else prev}"
            Text(line, style = Type.body)
        }
        Spacer(Modifier.height(14.dp))
        MonthLine(d, month, today, picked) { picked = it }
        Row(Modifier.padding(horizontal = 24.dp).padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Key(p.ink, month.format(monthOnly), false); if (d.last.spent > 0) Key(p.ink.copy(alpha = 0.62f), month.minusMonths(1).format(monthOnly), true)
            Spacer(Modifier.weight(1f)); Text("${money(d.now.income, decimals = false)} in", style = Type.label)
        }
    }
}

@Composable
private fun Key(color: Color, name: String, dashed: Boolean) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    Canvas(Modifier.size(18.dp, 3.dp)) { drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), if (dashed) 2.dp.toPx() else 3.dp.toPx(), StrokeCap.Round, if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null) }
    Text(name, style = Type.small, color = pal.ink.copy(alpha = 0.85f))
}

/** Running total for this month against last month. Touch it to see one day. */
@Composable
private fun MonthLine(d: HomeData, month: YearMonth, today: LocalDate, picked: Int?, onPick: (Int?) -> Unit) {
    val p = pal
    val days = month.lengthOfMonth()
    val lastDay = if (d.current) today.dayOfMonth else days
    fun run(m: Map<Int, Long>, n: Int): List<Long> { var t = 0L; return (1..n).map { t += m[it] ?: 0; t } }
    val now = remember(d) { run(d.now.byDay, lastDay) }
    val old = remember(d) { run(d.last.byDay, month.minusMonths(1).lengthOfMonth()) }
    val top = maxOf(now.lastOrNull() ?: 0, old.lastOrNull() ?: 0, 1)
    val grow = remember(month) { Animatable(0f) }
    LaunchedEffect(month) { grow.animateTo(1f, tween(800, easing = FastOutSlowInEasing)) }
    Canvas(
        Modifier.fillMaxWidth().height(112.dp).padding(horizontal = 24.dp)
            .semantics { contentDescription = "Running total for ${month.format(monthOnly)}, ${money(d.now.spent, decimals = false)}, against last month" }
            .pointerInput(month, lastDay) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun at(x: Float) = ((x / size.width) * (days - 1)).toInt().plus(1).coerceIn(1, lastDay)
                    onPick(at(down.position.x)); var moved = false
                    while (true) { val e = awaitPointerEvent(); val c = e.changes.first(); if (!c.pressed) break; if (kotlin.math.abs(c.position.x - down.position.x) > viewConfiguration.touchSlop) moved = true; onPick(at(c.position.x)); if (moved) c.consume() }
                }
            }
    ) {
        fun x(day: Int) = size.width * (day - 1) / (days - 1)
        fun y(v: Long) = size.height - (size.height - 10.dp.toPx()) * v / top - 4.dp.toPx()
        fun path(l: List<Long>) = Path().apply { l.forEachIndexed { i, v -> val px = x(minOf(i + 1, days)); if (i == 0) moveTo(px, y(v)) else { val bx = x(i); val m = (bx + px) / 2; cubicTo(m, y(l[i - 1]), m, y(v), px, y(v)) } } }
        if (old.isNotEmpty() && d.last.spent > 0) drawPath(path(old), p.ink.copy(alpha = 0.42f), style = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))))
        if (now.isNotEmpty()) clipRect(right = size.width * grow.value + 8.dp.toPx(), top = -10.dp.toPx(), bottom = size.height + 10.dp.toPx()) {
            val line = path(now)
            val fill = Path().apply { addPath(line); lineTo(x(now.size), size.height); lineTo(0f, size.height); close() }
            drawPath(fill, Brush.verticalGradient(listOf(p.accent.copy(alpha = 0.26f), p.accent.copy(alpha = 0f))))
            drawPath(line, p.ink, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val day = picked ?: now.size
            val o = Offset(x(day), y(now[day - 1]))
            if (picked != null) drawLine(p.ink.copy(alpha = 0.25f), Offset(o.x, 0f), Offset(o.x, size.height), 1.dp.toPx())
            drawCircle(p.satin[1], 7.dp.toPx(), o); drawCircle(p.ink, 4.5.dp.toPx(), o)
        }
    }
}

// ---------- pieces ----------

@Composable
private fun ShareBar(cats: List<Pair<String, Long>>, total: Long) = Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 10.dp).height(16.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
    cats.filter { it.second * 100 >= total }.forEach { (n, v) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(look(n).bar(), RoundedCornerShape(4.dp))) }
}

@Composable
private fun CategoryRow(name: String, value: Long, total: Long, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Bubble(look(name)); Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
        Text(name, style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val pc = value * 100 / maxOf(1, total)
        Text(if (pc < 1) "Under 1%" else "$pc%", style = Type.small, color = pal.soft)
    }
    Text(money(value, decimals = false), style = Type.amount)
}

@Composable
private fun AccountCard(name: String, v: Long, first: Boolean, onClick: () -> Unit) = Column(
    Modifier.tap(onClick = onClick).width(168.dp).height(108.dp).clip(RoundedCornerShape(26.dp)).then(if (first) Modifier.satin(pal) else Modifier.background(pal.card)).padding(16.dp),
) {
    val number = name.substringAfterLast(' ').takeIf { it.length in 3..4 && it.all(Char::isDigit) }
    Text(if (number != null) name.removeSuffix(" $number") else name, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(number?.let { "ending $it" } ?: " ", style = Type.small, color = if (first) pal.ink.copy(alpha = 0.75f) else pal.soft)
    Spacer(Modifier.weight(1f)); Text(money(v, decimals = false), style = Type.title)
}

@Composable
fun Nudge(icon: Int, text: String, action: String, onClick: () -> Unit) = Row(
    Modifier.padding(top = 10.dp).tap(onClick = onClick).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(pal.card).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Glyph(icon, null, size = 20.dp, tint = pal.accent); Spacer(Modifier.width(12.dp))
    Text(text, Modifier.weight(1f), style = Type.body); Spacer(Modifier.width(10.dp))
    Text(action, Modifier.clip(CircleShape).background(pal.satin[0]).padding(horizontal = 16.dp, vertical = 11.dp), style = Type.label)
}

@Composable
private fun ImportProgress() {
    val pr by MailSync.progress.collectAsState()
    val (done, all) = pr ?: return
    if (all < 40) return
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(pal.card).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text("Reading bank emails, $done of $all", style = Type.body)
        Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(pal.sunk)) { Box(Modifier.fillMaxWidth(done.toFloat() / all).fillMaxHeight().clip(CircleShape).background(pal.accent)) }
    }
}

@Composable
private fun Plain(name: String, value: String, onClick: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 20.dp, vertical = 11.dp)) {
    Text(name, Modifier.weight(1f), color = pal.soft); Spacer(Modifier.width(12.dp)); Text(value, style = Type.amount)
}

/** Says so when automatic capture has a hole in it, so that a low total is never mistaken for low spending. */
private fun captureProblem(c: android.content.Context): String? = when {
    !c.canReadSms() -> "SMS access is off, so bank messages are being missed"
    !c.canReadNotifications() -> "Notification access is off, so some app payments may be missed"
    c.app.settings.mailAddress == null -> "Connect Gmail to catch payments your banks don't text about"
    else -> c.app.settings.mailError
}
