package app.kharcha

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kharcha.core.*
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The text, email or notification a payment was read from. */
class Origin(val source: Source, val sender: String, val time: Long, val text: String)

private val whenFmt = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)

/** Shows where a payment came from, in the bank's own words. */
@Composable
fun Origins(e: Entry, modifier: Modifier = Modifier) {
    val list = live(e.id) { it.origins(e.id) } ?: return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (list.isEmpty()) Text("You added this by hand.", style = Type.small, color = pal.soft)
        list.forEach { o -> OriginBox(o, e.parsed.amountPaise) }
    }
}

@Composable
fun OriginBox(o: Origin, paise: Long) {
    run {
        run {
            var full by remember(o) { mutableStateOf(false) }
            val short = remember(o) { excerpt(o.text, paise) }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(pal.sunk).clickable(o.text.length > short.length || short.length > 200) { full = !full }.padding(horizontal = 14.dp, vertical = 11.dp).animateContentSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(when (o.source) { Source.EMAIL -> R.drawable.i_mail; Source.APP -> R.drawable.i_bell; else -> R.drawable.i_message_square_text }, null, size = 15.dp, tint = pal.accent)
                    Text(when (o.source) { Source.EMAIL -> "Email"; Source.APP -> "Notification"; else -> "Text" } + " from ${o.sender}", Modifier.padding(start = 8.dp).weight(1f), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(Instant.ofEpochMilli(o.time).atZone(IST).format(whenFmt), Modifier.padding(top = 1.dp, bottom = 5.dp), style = Type.small, color = pal.soft)
                Text(if (full) o.text else short, style = Type.small, maxLines = if (full) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Bank emails are long. Keeps the part around the amount. */
private fun excerpt(text: String, paise: Long): String {
    val flat = text.replace(Regex("\\s*\\n\\s*"), "\n")
    if (flat.length <= 340) return flat
    val r = paise / 100
    val at = listOf(money(r * 100).drop(1), "$r").firstNotNullOfOrNull { n -> flat.indexOf(n).takeIf { it >= 0 } } ?: 0
    // Start and end at a word, never inside one.
    val from = maxOf(0, at - 130).let { i -> if (i == 0) 0 else flat.indexOfAny(charArrayOf(' ', '\n'), i).let { w -> if (w in 0..at) w + 1 else i } }
    val to = minOf(flat.length, from + 330).let { i -> if (i == flat.length) i else flat.lastIndexOfAny(charArrayOf(' ', '\n'), i).let { w -> if (w > at) w else i } }
    return (if (from > 0) "…" else "") + flat.substring(from, to).trim() + if (to < flat.length) "…" else ""
}

/** The payments behind a figure. Tap one to see its text or email. */
@Composable
fun PaymentsBehind(name: String, note: String, entries: List<Entry>, onEdit: (Entry) -> Unit, onClose: () -> Unit) = Sheet(onClose) {
    var open by remember { mutableStateOf<Long?>(null) }
    var show by remember { mutableIntStateOf(30) }
    val list = remember(entries) { entries.sortedByDescending { it.parsed.time } }
    Text(name, style = Type.screen)
    Text(note, color = pal.soft)
    Panel {
        list.take(show).forEach { e ->
            EntryRow(e, true) { open = if (open == e.id) null else e.id }
            if (open == e.id) Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp)) {
                Origins(e)
                Text("Change this payment", Modifier.align(Alignment.End).padding(top = 4.dp).clip(CircleShape).clickable(role = Role.Button) { onClose(); onEdit(e) }.padding(horizontal = 10.dp, vertical = 10.dp), style = Type.label, color = pal.accent)
            }
        }
        if (list.size > show) Text("Show ${minOf(30, list.size - show)} more", Modifier.fillMaxWidth().clickable { show += 30 }.padding(horizontal = 20.dp, vertical = 14.dp), style = Type.label, color = pal.accent)
    }
}

fun countOf(n: Int) = if (n == 1) "1 payment" else "$n payments"
