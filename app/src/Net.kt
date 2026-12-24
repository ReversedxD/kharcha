package app.kharcha

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.kharcha.core.*
import java.time.YearMonth

/** The two honest figures: what you spent and what you got, with everything that cancels out taken away. */
@Composable
fun ActualScreen(month: YearMonth, onMonth: (YearMonth) -> Unit, onReview: () -> Unit, onEdit: (Entry) -> Unit) {
    var behind by remember { mutableStateOf<Actual.Line?>(null) }
    var year by rememberSaveable { mutableStateOf(false) }
    val latest = YearMonth.now(IST)
    val a = live(month, year) { s -> Actual.of(if (year) s.entries(latest.minusMonths(11).start(), latest.plusMonths(1).start()) else s.entries(month.start(), month.plusMonths(1).start())) } ?: return
    val ask = live { s -> Doubts.of(s.entries(), s.settled()).count { it is Doubt.Back } } ?: 0

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 150.dp)) {
        Row(Modifier.statusBarsPadding().padding(top = 10.dp, bottom = 14.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (year) "Last 12 months" else month.label(), Modifier.weight(1f).semantics { heading() }, style = Type.screen, maxLines = 1)
            if (!year) {
                RoundButton(R.drawable.i_chevron_left, "Previous month") { onMonth(month.minusMonths(1)) }; Spacer(Modifier.width(8.dp))
                RoundButton(R.drawable.i_chevron_right, "Next month", enabled = month < latest) { onMonth(month.plusMonths(1)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Month", !year) { year = false }; Chip("12 months", year) { year = true } }

        Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(36.dp)).satin(pal).padding(24.dp)) {
            Text("You actually spent", style = Type.body); Text(money(a.out.actual, decimals = false), style = Type.hero, maxLines = 1)
            Spacer(Modifier.height(20.dp))
            Text("You actually got", style = Type.body); Text(money(a.into.actual, decimals = false), style = Type.screen, maxLines = 1)
            Spacer(Modifier.height(20.dp))
            Text(if (a.kept >= 0) "${money(a.kept, decimals = false)} more came in than you spent" else "You spent ${money(-a.kept, decimals = false)} more than came in", style = Type.strong)
        }
        if (ask > 0) Nudge(R.drawable.i_arrow_left_right, if (ask == 1) "1 payment may have come back to you" else "$ask payments may have come back to you", "Check", onReview)

        if (a.into.made.isNotEmpty()) { Heading("Where it came from"); Panel { a.into.made.forEach { l -> Part(l, a.into.actual) { behind = l } } } }
        Heading("How your spending is worked out"); Steps("All money that went out", a.out, "Actually spent") { behind = it }
        Heading("How your income is worked out"); Steps("All money that came in", a.into, "Actually got") { behind = it }
    }
    behind?.let { l -> PaymentsBehind(l.name, "${countOf(l.entries.size)}, ${money(l.amount, decimals = false)}. Tap one to see its text or email.", l.entries, onEdit) { behind = null } }
}

@Composable
private fun Part(l: Actual.Line, total: Long, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Bubble(look(if (l.name == "Not labelled") Categories.UNLABELLED else l.name)); Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) { Text(l.name, style = Type.strong); val pc = l.amount * 100 / maxOf(1, total); Text(if (pc < 1) "Under 1%" else "$pc%", style = Type.small, color = pal.soft) }
    Text(money(l.amount, decimals = false), style = Type.amount)
}

/** Each bar starts where the one above ended, so you can see the raw figure shrink to the real one. */
@Composable
private fun Steps(first: String, s: Actual.Side, last: String, onOpen: (Actual.Line) -> Unit) = Panel {
    var left = s.raw
    Step(first, money(s.raw, decimals = false), 0f, 1f, pal.sunk, false, s.raw)
    s.less.forEach { l ->
        val end = left; left -= l.amount
        Step(l.name, "- " + money(l.amount, decimals = false), left.toFloat() / maxOf(1, s.raw), end.toFloat() / maxOf(1, s.raw), look("Subscriptions").bar(), false, s.raw, if (l.entries.isEmpty()) null else ({ onOpen(l) }))
    }
    Step(last, money(s.actual, decimals = false), 0f, s.actual.toFloat() / maxOf(1, s.raw), pal.strong, true, s.raw)
}

@Composable
private fun Step(name: String, value: String, from: Float, to: Float, color: Color, bold: Boolean, raw: Long, onClick: (() -> Unit)? = null) = Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 20.dp, vertical = 10.dp)) {
    Row { Text(name, Modifier.weight(1f), style = if (bold) Type.strong else Type.body, color = if (bold) pal.ink else pal.soft); Spacer(Modifier.width(12.dp)); Text(value, style = Type.amount); if (onClick != null) Glyph(R.drawable.i_chevron_right, null, Modifier.padding(start = 6.dp, top = 3.dp), size = 16.dp, tint = pal.soft) }
    if (raw > 0) BoxWithConstraints(Modifier.padding(top = 7.dp).fillMaxWidth().height(10.dp)) {
        val a = from.coerceIn(0f, 1f); val b = to.coerceIn(0f, 1f)
        Box(Modifier.offset(x = maxWidth * a).width(maxOf(maxWidth * (b - a), 4.dp)).fillMaxHeight().background(color, RoundedCornerShape(4.dp)))
    }
}
