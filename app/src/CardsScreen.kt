package app.kharcha

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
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
private val mon = fmt("MMM"); private val dMon = fmt("d MMMM")

/** Each card, one swipe apart: what it owes, what it spent and what it is used for. */
@Composable
fun CardsScreen(start: String, onCard: (String) -> Unit, onEdit: (Entry) -> Unit, onBack: () -> Unit) {
    val today = LocalDate.now(IST)
    val data = live { s -> val b = s.bills(); CardBook.of(s.entries(), b.map { it.first }, today) to b.associate { it.first.sentAt to it.second } } ?: return
    val (cards, notes) = data
    if (cards.isEmpty()) { Text("No cards yet.", Modifier.statusBarsPadding().padding(24.dp)); return }
    val pager = rememberPagerState(cards.indexOfFirst { it.name == start }.coerceAtLeast(0)) { cards.size }
    LaunchedEffect(pager.currentPage) { onCard(cards[pager.currentPage].name) }
    var behind by remember { mutableStateOf<Pair<String, Actual.Line>?>(null) }
    val c = cards[pager.currentPage]

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
        Row(Modifier.statusBarsPadding().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.i_chevron_left, "Back", onClick = onBack)
            Text("Your cards", Modifier.weight(1f).padding(start = 14.dp).semantics { heading() }, style = Type.screen)
            Text("${pager.currentPage + 1} of ${cards.size}", style = Type.label, color = pal.soft)
        }
        HorizontalPager(pager, contentPadding = PaddingValues(horizontal = 30.dp), pageSpacing = 12.dp) { i -> CardFace(cards[i]) }
        Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(c.name, style = Type.title); Text((c.account.last4?.let { "ending $it" } ?: if (c.isCard) "Credit card" else "Account"), style = Type.small, color = pal.soft) }
            Column(horizontalAlignment = Alignment.End) { Text(money(c.thisMonth, decimals = false), style = Type.title); Text("this month", style = Type.small, color = pal.soft) }
        }

        Column(Modifier.padding(horizontal = 18.dp)) {
            c.bill?.let { BillPanel(it, notes[it.bill.sentAt], today) { l -> behind = "${c.name}: ${l.name.lowercase()}" to l } } ?: if (c.isCard) Text(c.silentSince?.let { "No bill message since the one due ${it.format(dMon)}. Your bank may have stopped sending them." } ?: "This bank hasn't sent a bill amount for this card.", Modifier.padding(start = 6.dp, top = 18.dp), style = Type.small, color = pal.soft) else Unit
            Heading("Spending"); Months(c) { m -> behind = "${c.name}, ${m.label()}" to c.entries.filter { YearMonth.from(it.parsed.time.date()) == m }.let { l -> Actual.Line(m.label(), l.sumOf { it.parsed.amountPaise }, l) } }
            Heading("Used for"); Shares(c.categories, c.total, true) { l -> behind = "${l.name} on ${c.name}" to l }
            Heading("Top places"); Shares(c.places, c.total, false) { l -> behind = "${l.name} on ${c.name}" to l }
            if (c.cashback.amount > 0 || c.fees.entries.isNotEmpty()) {
                Heading("Cost and cashback, 12 months")
                Panel {
                    if (c.fees.entries.isNotEmpty()) Line("Fees and interest", money(maxOf(0, c.fees.amount), decimals = false), pal.ink) { behind = "Fees on ${c.name}" to c.fees }
                    if (c.cashback.amount > 0) Line("Cashback", "+" + money(c.cashback.amount, decimals = false), pal.good) { behind = "Cashback on ${c.name}" to c.cashback }
                }
            }
        }
    }
    behind?.let { (name, l) -> PaymentsBehind(name, "${countOf(l.entries.size)}, ${money(l.amount, decimals = false)}. Tap one to see its text or email.", l.entries, onEdit) { behind = null } }
}

// ---------- the card itself ----------

/** Colours that hint at the real card without copying its artwork. */
private class Skin(val a: Long, val b: Long, val c: Long, val dark: Boolean)

private fun skin(p: CardPage): Skin {
    val n = p.name.lowercase(); val bank = p.account.bank.orEmpty().lowercase()
    return when {
        "amazon" in n -> Skin(0xFF2B2A33, 0xFF4A4552, 0xFF8A6A3E, true)
        "coral" in n -> Skin(0xFFF6B7A4, 0xFFFAD9CC, 0xFFEFA08C, false)
        "millennia" in n -> Skin(0xFF9DB8F2, 0xFFCBDCFB, 0xFF86A3EA, false)
        "flipkart" in n -> Skin(0xFFF8DB82, 0xFFFCEFC0, 0xFF9FC0F5, false)
        "cashback" in n || bank == "sbi card" -> Skin(0xFFA9DCD2, 0xFFD9F1EA, 0xFF8CC7DC, false)
        "scapia" in n && "visa" in n -> Skin(0xFFF7C6A3, 0xFFFBE3CF, 0xFFF3A98F, false)
        "scapia" in n -> Skin(0xFFBFD8C0, 0xFFE2EFDC, 0xFFF3CFA5, false)
        "slice" in n -> Skin(0xFFC9A7F0, 0xFFE8D8FB, 0xFFB48BE8, false)
        "kotak" in n -> Skin(0xFFF0A9A9, 0xFFF9D9D6, 0xFFE58F95, false)
        "hdfc" in bank -> Skin(0xFF2F3F74, 0xFF4C5F9E, 0xFF7C6BB8, true)
        else -> Skin(0xFFD9CDF6, 0xFFE9DEF8, 0xFFDDD6F8, false)
    }
}

/** The bank's own picture, where there is one. The others are drawn. */
private fun photo(p: CardPage): Int? = p.name.lowercase().let { n -> if (!p.isCard) null else when { "millennia" in n -> R.drawable.card_millennia; "amazon" in n -> R.drawable.card_amazon; "flipkart" in n -> R.drawable.card_flipkart; "cashback" in n -> R.drawable.card_sbi; "coral" in n -> R.drawable.card_coral; "scapia" in n && "visa" in n -> R.drawable.card_scapia_visa; "scapia" in n && "rupay" in n -> R.drawable.card_scapia_rupay; "slice" in n -> R.drawable.card_slice; else -> null } }

@Composable
private fun CardFace(p: CardPage) {
    val shape = RoundedCornerShape(22.dp)
    photo(p)?.let { Image(androidx.compose.ui.res.painterResource(it), p.name, Modifier.fillMaxWidth().aspectRatio(1.586f).clip(shape), contentScale = androidx.compose.ui.layout.ContentScale.Crop); return }
    val s = remember(p.name) { skin(p) }
    val ink = if (s.dark) Color(0xFFFBF8F3) else Color(0xFF241A35)
    val face = Palette(s.dark, pal.bg, pal.card, pal.sunk, pal.line, ink, ink, ink, ink, ink, ink, ink, listOf(Color(s.a), Color(s.b), Color(s.b), Color(s.c)), Color.White, Color(if (s.dark) 0xFF000000 else 0xFF6B4A8E))
    val net = p.name.lowercase().let { if ("rupay" in it) "RuPay" else if ("visa" in it) "Visa" else null }
    Column(Modifier.fillMaxWidth().aspectRatio(1.586f).clip(RoundedCornerShape(26.dp)).cardSatin(face).padding(22.dp)) {
        Row { Text(p.name, Modifier.weight(1f), style = Type.title, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(if (p.isCard) "Credit" else "Account", style = Type.small, color = ink.copy(alpha = 0.8f)) }
        Spacer(Modifier.height(14.dp))
        if (p.isCard) Canvas(Modifier.size(38.dp, 28.dp)) {
            val line = ink.copy(alpha = 0.45f); val w = 1.2.dp.toPx()
            drawRoundRect(Color(0xFFEBD9A8), cornerRadius = CornerRadius(6.dp.toPx())); drawRoundRect(line, cornerRadius = CornerRadius(6.dp.toPx()), style = Stroke(w))
            for (y in listOf(0.34f, 0.66f)) { drawLine(line, Offset(0f, size.height * y), Offset(size.width * 0.34f, size.height * y), w); drawLine(line, Offset(size.width * 0.66f, size.height * y), Offset(size.width, size.height * y), w) }
            drawLine(line, Offset(size.width * 0.34f, 0f), Offset(size.width * 0.34f, size.height), w); drawLine(line, Offset(size.width * 0.66f, 0f), Offset(size.width * 0.66f, size.height), w)
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) { Text(p.account.last4?.let { "•••• $it" } ?: " ", Modifier.weight(1f), style = Type.label, color = ink); if (net != null) Text(net, style = Type.title, color = ink) }
    }
}

/** The same satin as the rest of the app, dyed in the card's colours. */
private fun Modifier.cardSatin(p: Palette) = satin(p)

// ---------- bill ----------

@Composable
private fun BillPanel(s: BillState, note: Origin?, today: LocalDate, onOpen: (Actual.Line) -> Unit) {
    var proof by remember(s.bill) { mutableStateOf(false) }
    val b = s.bill; val days = ChronoUnit.DAYS.between(today, b.due)
    val (text, tone) = when {
        b.totalPaise <= 0 && !b.estimated -> "Nothing to pay" to pal.good
        s.settled -> "Paid" to pal.good
        days < 0 -> "Was due ${b.due.format(dMon)}" to pal.bad
        days == 0L -> "Due today" to pal.bad
        days <= 3 -> "Due in $days ${if (days == 1L) "day" else "days"}" to pal.bad
        else -> "Due in $days days" to pal.ink
    }
    Column(Modifier.padding(top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.card).animateContentSize()) {
        Column(Modifier.fillMaxWidth().clickable { proof = !proof }.padding(20.dp)) {
            Row { Text(if (b.totalPaise < 0) "Money left on the card" else if (b.estimated) "Statement ready" else "Latest bill", Modifier.weight(1f), color = pal.soft); Text(text, style = Type.label, color = tone) }
            Text((if (b.estimated) "about " else "") + money(kotlin.math.abs(b.totalPaise), decimals = !b.estimated && b.totalPaise % 100 != 0L), style = Type.screen)
            if (b.estimated) Text("Your bank's email doesn't say how much. This is a guess from your payments. The exact amount shows once you've paid and the bank texts you.", Modifier.padding(bottom = 6.dp), style = Type.small, color = pal.soft)
            if (b.account.bank == "Scapia") Text("One bill for both Scapia cards", style = Type.small, color = pal.soft)
            if (b.estimated) Text("Pay by ${b.due.format(dMon)}", style = Type.body)
            else if (b.totalPaise > 0) {
                if (!s.settled && s.paid.amount > 0) {
                    Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(pal.sunk)) { Box(Modifier.fillMaxWidth((s.paid.amount.toFloat() / b.totalPaise).coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(pal.good)) }
                    Text("${if (b.estimated) "about " else ""}${money(s.left, decimals = !b.estimated && s.left % 100 != 0L)} left to pay by ${b.due.format(dMon)}", style = Type.body)
                } else Text(if (s.settled) "Due date ${b.due.format(dMon)}" else "Pay by ${b.due.format(dMon)}" + (b.minPaise?.let { ", at least ${money(it)}" } ?: ""), style = Type.body)
            }
            if (proof && note != null) Box(Modifier.padding(top = 12.dp)) { OriginBox(note, kotlin.math.abs(b.totalPaise)) }
        }
        if (s.paid.entries.isNotEmpty()) Line(s.paid.name, money(s.paid.amount), pal.ink) { onOpen(s.paid) }
        s.lastPaid?.let { l -> Line("Last bill, paid ${l.entries.first().parsed.time.date().format(dMon)}", money(l.amount), pal.ink) { onOpen(l) } }
        Line("Spent since this bill", money(s.since.amount, decimals = false), pal.ink) { onOpen(s.since) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Line(name: String, value: String, tone: Color, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), color = pal.soft); Text(value, style = Type.amount, color = tone); Glyph(R.drawable.i_chevron_right, null, Modifier.padding(start = 6.dp), size = 16.dp, tint = pal.soft)
}

// ---------- spending ----------

@Composable
private fun Months(p: CardPage, onOpen: (YearMonth) -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.card).padding(top = 20.dp, start = 20.dp, end = 20.dp, bottom = 8.dp)) {
    var picked by remember(p.name) { mutableIntStateOf(11) }
    val (m, v) = p.months[picked]; val quiet = if (pal.dark) Color(0xFF4A3B70) else pal.satin[0]; val on = if (pal.dark) Color(0xFF9079E6) else Color(0xFF7A5FD6); val line = pal.line
    val used = p.months.dropLast(1).map { it.second }.dropWhile { it == 0L }; val usual = if (used.isEmpty()) 0L else used.sum() / used.size
    Row { Column(Modifier.weight(1f)) { Text(m.label(), color = pal.soft); Text(money(v, decimals = false), style = Type.title) }; if (usual > 0) Column(horizontalAlignment = Alignment.End) { Text("Average", color = pal.soft); Text(money(usual, decimals = false), style = Type.title) } }
    val top = maxOf(1L, p.months.maxOf { it.second })
    Canvas(Modifier.padding(top = 16.dp).fillMaxWidth().height(110.dp).semantics { contentDescription = "Spending on ${p.name} in each of the last 12 months" }.pointerInput(p.name) { detectTapGestures { o -> picked = (o.x / (size.width / 12f)).toInt().coerceIn(0, 11) } }) {
        val slot = size.width / 12; val w = minOf(slot - 5.dp.toPx(), 22.dp.toPx()); val r = CornerRadius(4.dp.toPx())
        p.months.forEachIndexed { i, (_, x) -> if (x > 0) { val h = maxOf(3.dp.toPx(), size.height * x / top); val l = slot * i + (slot - w) / 2; drawPath(Path().apply { addRoundRect(RoundRect(Rect(l, size.height - h, l + w, size.height), topLeft = r, topRight = r)) }, if (i == picked) on else quiet) } }
        drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    }
    Row(Modifier.padding(top = 6.dp)) { p.months.forEachIndexed { i, (x, _) -> Text(x.format(mon).take(1), Modifier.weight(1f), style = Type.small, textAlign = TextAlign.Center, color = if (i == picked) pal.ink else pal.soft) } }
    Text(if (v > 0) "See the payments" else "No spending", Modifier.align(Alignment.CenterHorizontally).clip(CircleShape).clickable(v > 0) { onOpen(m) }.padding(12.dp), style = Type.label, color = if (v > 0) pal.accent else pal.soft)
}

@Composable
private fun Shares(lines: List<Actual.Line>, total: Long, categories: Boolean, onOpen: (Actual.Line) -> Unit) {
    var all by remember(lines) { mutableStateOf(false) }
    Panel {
        lines.take(if (all) 20 else 4).forEach { l ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(l) }.padding(horizontal = 18.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                val k = look(if (categories) l.name else l.entries.last().category)
                Bubble(k); Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row { Text(l.name, Modifier.weight(1f), style = Type.strong, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(money(l.amount, decimals = false), style = Type.amount) }
                    if (categories) Box(Modifier.padding(top = 6.dp).fillMaxWidth(maxOf(0.02f, l.amount.toFloat() / maxOf(1, lines.first().amount))).height(7.dp).background(k.bar(), RoundedCornerShape(4.dp)))
                    else Text(countOf(l.entries.size), style = Type.small, color = pal.soft)
                }
            }
        }
        if (lines.size > 4) Text(if (all) "Show less" else "Show more", Modifier.fillMaxWidth().clickable { all = !all }.padding(horizontal = 20.dp, vertical = 14.dp), style = Type.label, color = pal.accent)
    }
}
