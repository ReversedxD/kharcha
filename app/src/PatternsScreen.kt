package app.kharcha

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.kharcha.core.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private fun fmt(p: String) = DateTimeFormatter.ofPattern(p, Locale.ENGLISH)
private val mon = fmt("MMM"); private val dMon = fmt("d MMM")

/** Checked for colour blindness and contrast; each is also named wherever it appears. */
private val repeatColor: Color @Composable get() = if (pal.dark) Color(0xFF9079E6) else Color(0xFF7A5FD6)
private val regularColor: Color @Composable get() = if (pal.dark) Color(0xFF2FA08A) else Color(0xFF1FA58C)
private val oneOffColor: Color @Composable get() = if (pal.dark) Color(0xFFD0703A) else Color(0xFFE8743B)

private enum class Part(val label: String) { REPEATING("Repeating"), PLACES("Places"), HABITS("Habits"), ONE_OFFS("One-offs") }
private enum class Rank(val label: String) { MONEY("Most money"), VISITS("Most often"), NEW("New lately") }

@Composable
fun PatternsScreen(onEdit: (Entry) -> Unit) {
    val today = LocalDate.now(IST)
    val (p, habits, fresh) = live { s -> Patterns.of(s.entries(), today).let { Triple(it, Habits.of(it, today), Places.newLately(it, today)) } } ?: return
    var rank by rememberSaveable { mutableStateOf(Rank.MONEY) }
    var part by rememberSaveable { mutableStateOf(Part.REPEATING) }
    var open by remember { mutableStateOf<Triple<String, String, List<Entry>>?>(null) }
    fun sum(l: List<Entry>) = l.filter { it.parsed.currency == "INR" }.sumOf { it.parsed.amountPaise }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 150.dp)) {
        item { Text("Patterns", Modifier.statusBarsPadding().padding(top = 14.dp, bottom = 18.dp, start = 4.dp).semantics { heading() }, style = Type.screen) }
        item {
            val shares = listOf(
                Triple("Repeating", sum((p.repeating + p.stopped).flatMap { it.entries }), repeatColor), Triple("Regulars", sum(p.regulars.flatMap { it.entries }), regularColor),
                Triple("One-offs", sum(p.oneOffs), oneOffColor), Triple("The rest", sum(p.rest), pal.ink.copy(alpha = 0.30f)),
            )
            Overview(p, shares) { i -> listOf(Part.REPEATING, Part.PLACES, Part.ONE_OFFS).getOrNull(i)?.let { part = it } }
        }
        item {
            Row(Modifier.padding(top = 16.dp).fillMaxWidth().clip(CircleShape).background(pal.sunk).padding(4.dp)) {
                Part.entries.forEach { x ->
                    Box(Modifier.weight(1f).height(44.dp).clip(CircleShape).background(if (part == x) pal.card else Color.Transparent).clickable(role = Role.Tab) { part = x }.semantics { selected = part == x }, contentAlignment = Alignment.Center) {
                        Text(x.label, style = Type.label, color = if (part == x) pal.ink else pal.soft)
                    }
                }
            }
        }
        when (part) {
            Part.REPEATING -> {
                if (p.repeating.isEmpty()) item { Empty("Nothing repeats on a schedule yet. It takes three payments to spot one.") }
                val (soon, later) = p.repeating.partition { ChronoUnit.DAYS.between(today, it.next) <= 14 }
                if (soon.isNotEmpty()) { item { Heading("Next two weeks") }; item { Panel { soon.forEach { r -> RepeatRow(r, today) { open = Triple(title(r.last), why(r), r.entries) } } } } }
                if (later.isNotEmpty()) { item { Heading("Later") }; item { Panel { later.forEach { r -> RepeatRow(r, today) { open = Triple(title(r.last), why(r), r.entries) } } } } }
                if (p.stopped.isNotEmpty()) { item { Heading("Stopped") }; item { Panel { p.stopped.forEach { r -> StoppedRow(r) { open = Triple(title(r.last), why(r), r.entries) } } } } }
            }
            Part.PLACES -> {
                item { Row(Modifier.padding(top = 16.dp, bottom = 14.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Rank.entries.forEach { x -> Chip(x.label, rank == x) { rank = x } } } }
                val list = when (rank) { Rank.MONEY -> p.regulars; Rank.VISITS -> p.regulars.sortedByDescending { it.entries.size }; Rank.NEW -> fresh }
                if (list.isEmpty()) item { Empty(if (rank == Rank.NEW) "Nowhere new in the last three months. A place shows here after three payments." else "No regular places yet.") }
                else item { Panel { list.take(20).forEach { r -> RegularRow(r, rank) { open = Triple(title(r.entries.last()), "${countOf(r.entries.size)}, ${money(sum(r.entries), decimals = false)} ${if (rank == Rank.NEW) "since ${r.entries.first().parsed.time.date().format(dMon)}" else "in 12 months"}. Tap one to see its text or email.", r.entries) } } } }
                if (list.isNotEmpty()) item { Text((if (rank == Rank.NEW) "First paid in the last three months, and at least three times since." else "Places and people you pay often, but not on a schedule.") + " The bars are the last 12 months.", Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp), style = Type.small, color = pal.soft) }
            }
            Part.HABITS -> {
                if (habits == null) item { Empty("Not enough payments yet. This fills in after about two months.") } else {
                    item { WeekMap(habits) { c -> open = Triple("${c.day.full()} ${c.part.label.lowercase()}", "${countOf(c.entries.size)}, ${money(sum(c.entries), decimals = false)} since ${habits.from.format(dMon)}. Tap one to see its text or email.", c.entries) } }
                    item { Heading("What stands out") }
                    item { Panel { habits.notes.forEach { n -> NoteRow(n) { name -> open = Triple(name, "${countOf(n.entries.size)}, ${money(sum(n.entries), decimals = false)} since ${habits.from.format(dMon)}. Tap one to see its text or email.", n.entries) } } } }
                    item { Text("Everyday payments only. Bills, rent, subscriptions and anything of ${money(Patterns.BIG)} or more are left out. Payments after midnight count towards the night before.", Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp), style = Type.small, color = pal.soft) }
                }
            }
            Part.ONE_OFFS -> {
                item { MonthsChart(p) }
                if (p.oneOffs.isEmpty()) item { Empty("No single payments of ${money(Patterns.BIG)} or more.") }
                p.oneOffs.groupBy { YearMonth.from(it.parsed.time.date()) }.forEach { (m, l) ->
                    item(key = "$m") { Heading(m.label()); Panel { l.forEach { EntryRow(it, true) { onEdit(it) } } } }
                }
            }
        }
    }
    open?.let { (name, note, l) -> PaymentsBehind(name, note, l, onEdit) { open = null } }
}

/** Whole percentages that add up to 100: the largest remainders are rounded up. */
private fun percents(l: List<Long>): List<Long> {
    val t = l.sum(); if (t <= 0) return l.map { 0 }
    val base = l.map { it * 100 / t }; val up = l.indices.sortedByDescending { l[it] * 100 % t }.take((100 - base.sum()).toInt()).toSet()
    return base.mapIndexed { i, v -> if (i in up) v + 1 else v }
}

/** Why a payment counts as repeating, in one sentence. */
private fun why(r: Patterns.Repeat): String {
    val d = r.entries.map { it.parsed.time.date() }
    return "${countOf(r.entries.size)} about every ${r.every.word}, from ${d.first().format(dMon)} to ${d.last().format(dMon)}. Tap one to see its text or email."
}

@Composable
private fun Empty(t: String) = Text(t, Modifier.padding(horizontal = 6.dp, vertical = 24.dp), color = pal.soft)

// ---------- overview ----------

@Composable
private fun Overview(p: Patterns, shares: List<Triple<String, Long, Color>>, onPick: (Int) -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).satin(pal).padding(24.dp)) {
    val total = maxOf(1, shares.sumOf { it.second })
    Text("Repeating payments cost you", style = Type.body)
    Row(verticalAlignment = Alignment.Bottom) { Text(money(p.monthlyCost, decimals = false), style = Type.hero, maxLines = 1); Text("a month", Modifier.padding(start = 8.dp, bottom = 9.dp), style = Type.body) }
    val abroad = p.repeating.filter { !it.inRupees }.groupBy { it.last.parsed.currency }.map { (c, l) -> money(l.sumOf { it.monthly }, c) }
    if (abroad.isNotEmpty()) Text("plus ${abroad.joinToString(" and ")}", style = Type.body)
    Text("Where the last 12 months went", Modifier.padding(top = 22.dp, bottom = 9.dp), style = Type.small, color = pal.ink.copy(alpha = 0.8f))
    Row(Modifier.fillMaxWidth().height(18.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(3.dp)) { shares.filter { it.second * 100 >= total }.forEach { (_, v, c) -> Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(c, RoundedCornerShape(4.dp))) } }
    Row(Modifier.padding(top = 12.dp).fillMaxWidth()) {
        val pcs = percents(shares.map { it.second })
        shares.forEachIndexed { i, (n, _, c) -> Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(i < 3) { onPick(i) }) {
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(8.dp).background(c, CircleShape)); Text("${pcs[i]}%", Modifier.padding(start = 6.dp), style = Type.label) }
            Text(n, style = Type.small, color = pal.ink.copy(alpha = 0.8f), maxLines = 1)
        } }
    }
}

// ---------- repeating ----------

@Composable
private fun RepeatRow(r: Patterns.Repeat, today: LocalDate, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    // A small calendar leaf: the date matters more than the category here.
    Column(Modifier.width(48.dp).clip(RoundedCornerShape(16.dp)).background(look(r.last).back()).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(r.next.format(mon), style = Type.small.copy(fontSize = 12.sp, lineHeight = 14.sp), color = look(r.last).front()); Text("${r.next.dayOfMonth}", style = Type.title, color = look(r.last).front())
    }
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
        Text(title(r.last), style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val d = ChronoUnit.DAYS.between(today, r.next)
        Text((if (d < 0) "Expected ${if (d == -1L) "yesterday" else "${-d} days ago"}" else if (d == 0L) "Today" else if (d == 1L) "Tomorrow" else "In $d days") + "  ·  every ${r.every.word}", style = Type.small, color = pal.soft)
        if (r.changedBy != 0L) Text(if (r.changedBy > 0) "Went up by ${money(r.changedBy)}" else "Went down by ${money(-r.changedBy)}", style = Type.label, color = if (r.changedBy > 0) pal.bad else pal.good)
    }
    Spacer(Modifier.width(10.dp))
    Text((if (r.fixed) "" else "about ") + money(if (r.fixed) r.usual else (r.usual + 500) / 1000 * 1000, r.last.parsed.currency, decimals = r.fixed && r.usual % 100 != 0L), style = Type.amount)
}

@Composable
private fun StoppedRow(r: Patterns.Repeat, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Bubble(look(r.last), 48.dp); Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) { Text(title(r.last), style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("Last paid ${r.last.parsed.time.date().format(dMon)}  ·  was every ${r.every.word}", style = Type.small, color = pal.soft) }
    Text(money(r.usual, r.last.parsed.currency, decimals = false), style = Type.amount, color = pal.soft)
}

// ---------- regulars ----------

@Composable
private fun RegularRow(r: Patterns.Regular, rank: Rank, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
    Bubble(look(r.entries.last())); Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
        Text(title(r.entries.last()), style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (rank == Rank.MONEY) "usually ${money(r.usual, decimals = false)}" else "${money(r.monthly, decimals = false)} a month", style = Type.small, color = pal.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val c = regularColor; val quiet = pal.line; val top = maxOf(1L, r.byMonth.max())
    Canvas(Modifier.padding(horizontal = 10.dp).size(64.dp, 28.dp).semantics { contentDescription = "Last 12 months" }) {
        val slot = size.width / r.byMonth.size; val w = slot - 2.dp.toPx()
        r.byMonth.forEachIndexed { i, v -> val h = if (v == 0L) 2.dp.toPx() else maxOf(4.dp.toPx(), size.height * v / top); drawRoundRect(if (v == 0L) quiet else c, Offset(i * slot, size.height - h), Size(w, h), CornerRadius(1.5.dp.toPx())) }
    }
    Column(Modifier.widthIn(min = 66.dp), horizontalAlignment = Alignment.End) { Text(if (rank == Rank.MONEY) money(r.monthly, decimals = false) else "${r.entries.size}", style = Type.amount); Text(if (rank == Rank.MONEY) "a month" else "payments", style = Type.small, color = pal.soft) }
}

// ---------- habits ----------

private fun DayOfWeek.full() = getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)

/** One colour, pale to strong: more money. Kept clear of the panel behind it in both themes. */
private val heat: Pair<Color, Color> @Composable get() = if (pal.dark) Color(0xFF3A3056) to Color(0xFFC3B1FA) else Color(0xFFEFE9FC) to Color(0xFF6F52CC)

/** Days across, time of day down. Tap a square for its figures. */
@Composable
private fun WeekMap(h: Habits, onOpen: (Habits.Cell) -> Unit) = Column(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.card).padding(20.dp)) {
    var day by rememberSaveable { mutableIntStateOf(h.biggest.day.ordinal) }; var part by rememberSaveable { mutableIntStateOf(h.biggest.part.ordinal) }
    val c = h.cells[day][part]; val (low, high) = heat
    // From the quietest square to the busiest, so ordinary differences are visible. Empty squares stay grey.
    val top = h.biggest.perWeek; val floor = h.cells.flatten().filter { it.perWeek > 0 }.minOf { it.perWeek }
    Text("${c.day.full()} ${c.part.label.lowercase()}", style = Type.title)
    Text(if (c.entries.isEmpty()) "No payments" else "about ${money((c.perWeek + 500) / 1000 * 1000, decimals = false)} a week, ${c.part.hours}", color = pal.soft)
    Row(Modifier.padding(top = 18.dp)) {
        Spacer(Modifier.width(78.dp))
        DayOfWeek.entries.forEach { d -> Text(d.full().take(1), Modifier.weight(1f), style = Type.small, textAlign = TextAlign.Center, color = if (d.ordinal == day) pal.ink else pal.soft) }
    }
    Habits.Part.entries.forEach { t ->
        Row(Modifier.padding(top = 4.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.label, Modifier.width(78.dp), style = Type.small, color = if (t.ordinal == part) pal.ink else pal.soft, maxLines = 1)
            DayOfWeek.entries.forEach { d ->
                val x = h.cells[d.ordinal][t.ordinal]; val on = d.ordinal == day && t.ordinal == part
                Box(
                    Modifier.weight(1f).fillMaxHeight().padding(2.dp).then(if (on) Modifier.border(2.dp, pal.ink, RoundedCornerShape(12.dp)).padding(4.dp) else Modifier).clip(RoundedCornerShape(if (on) 8.dp else 12.dp))
                        .background(if (x.perWeek == 0L) pal.sunk else lerp(low, high, if (top == floor) 1f else (x.perWeek - floor).toFloat() / (top - floor)))
                        .clickable(role = Role.Button) { day = d.ordinal; part = t.ordinal }.semantics { selected = on; contentDescription = "${d.full()} ${t.label.lowercase()}, ${money(x.perWeek, decimals = false)} a week" },
                )
            }
        }
    }
    Row(Modifier.padding(top = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Less", style = Type.small, color = pal.soft)
        Box(Modifier.padding(horizontal = 8.dp).size(72.dp, 8.dp).background(Brush.horizontalGradient(listOf(low, high)), CircleShape))
        Text("More", Modifier.weight(1f), style = Type.small, color = pal.soft)
        if (c.entries.isNotEmpty()) Text("See ${countOf(c.entries.size)}", Modifier.clip(CircleShape).clickable(role = Role.Button) { onOpen(c) }.padding(horizontal = 10.dp, vertical = 10.dp), style = Type.label, color = pal.accent)
    }
}

@Composable
private fun NoteRow(n: Habits.Note, onOpen: (String) -> Unit) {
    val (name, line) = when (n.kind) {
        Habits.Kind.BIG_DAY -> "${n.day!!.full()} is your biggest day" to "${n.money}% more than an average day"
        Habits.Kind.LATE -> "Late nights" to "${n.count}% of payments, ${n.money}% of the money" + (n.mostly?.let { ", mostly ${it.lowercase()}" } ?: "")
        Habits.Kind.SMALL -> "Payments under ${money(Habits.SMALL)}" to "${n.count}% of payments, but ${n.money}% of the money"
        Habits.Kind.WEEKEND -> "Weekends" to if (kotlin.math.abs(n.money) < 8) "About the same a day as weekdays" else "${kotlin.math.abs(n.money)}% ${if (n.money > 0) "more" else "less"} a day than weekdays"
    }
    Row(Modifier.fillMaxWidth().clickable { onOpen(if (n.kind == Habits.Kind.BIG_DAY) "${n.day!!.full()}s" else name) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(name, style = Type.strong); Text(line, style = Type.small, color = pal.soft) }
        Column(Modifier.padding(start = 10.dp), horizontalAlignment = Alignment.End) { Text(money(n.perMonth, decimals = false), style = Type.amount); Text("a month", style = Type.small, color = pal.soft) }
    }
}

// ---------- one-offs ----------

/** What each month would have been without its big single payments. Tap a month for its figures. */
@Composable
private fun MonthsChart(p: Patterns) = Column(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.card).padding(20.dp)) {
    var picked by remember { mutableIntStateOf(p.months.lastIndex) }
    val m = p.months[picked]; val plain = if (pal.dark) Color(0xFF4A3B70) else pal.satin[0]; val strong = if (pal.dark) Color(0xFF9079E6) else Color(0xFFA48AE8); val hot = oneOffColor; val ink = pal.ink; val line = pal.line
    Text(m.month.label(), style = Type.title)
    Text(if (m.oneOff == 0L) "${money(m.ordinary, decimals = false)}, no big one-offs" else "${money(m.ordinary, decimals = false)} ordinary, plus ${money(m.oneOff, decimals = false)} in one-offs", style = Type.body, color = pal.soft)
    val top = maxOf(1L, p.months.maxOf { it.ordinary + it.oneOff })
    Canvas(
        Modifier.padding(top = 18.dp).fillMaxWidth().height(150.dp).semantics { contentDescription = "Spending in each of the last 12 months, split into ordinary and one-off" }
            .pointerInput(Unit) { detectTapGestures { o -> picked = (o.x / (size.width / 12f)).toInt().coerceIn(0, 11) } },
    ) {
        val slot = size.width / 12; val w = minOf(slot - 5.dp.toPx(), 22.dp.toPx()); val r = CornerRadius(4.dp.toPx())
        p.months.forEachIndexed { i, x ->
            val left = slot * i + (slot - w) / 2; val a = size.height * x.ordinary / top; val b = size.height * x.oneOff / top; val gap = if (a > 0 && b > 0) 2.dp.toPx() else 0f
            val dim = if (i == picked) 1f else 0.55f
            if (a > 0) drawPath(Path().apply { addRoundRect(if (b > 0) RoundRect(Rect(left, size.height - a, left + w, size.height)) else RoundRect(Rect(left, size.height - a, left + w, size.height), topLeft = r, topRight = r)) }, if (i == picked) strong else plain)
            if (b > 0) drawPath(Path().apply { addRoundRect(RoundRect(Rect(left, maxOf(0f, size.height - a - b), left + w, size.height - a - gap), topLeft = r, topRight = r)) }, hot.copy(alpha = dim))
        }
        val usual = size.height - size.height * p.usualMonth / top
        if (p.usualMonth > 0) drawLine(ink.copy(alpha = 0.55f), Offset(0f, usual), Offset(size.width, usual), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())))
        drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    }
    Row(Modifier.padding(top = 6.dp).fillMaxWidth()) { p.months.forEachIndexed { i, x -> Text(x.month.format(mon).take(1), Modifier.weight(1f), style = Type.small, textAlign = TextAlign.Center, color = if (i == picked) pal.ink else pal.soft) } }
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) { Dot(plain, "Ordinary"); Dot(hot, "One-offs of ${money(Patterns.BIG)} or more") }
    if (p.usualMonth > 0) Text("The dashed line is your usual month without one-offs: ${money(p.usualMonth, decimals = false)}.", Modifier.padding(top = 10.dp), style = Type.small, color = pal.soft)
}

@Composable
private fun Dot(c: Color, t: String) = Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(10.dp).background(c, RoundedCornerShape(3.dp))); Text(t, Modifier.padding(start = 7.dp), style = Type.small, color = pal.soft) }
