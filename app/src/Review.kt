package app.kharcha

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kharcha.core.*
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val whenFmt = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)

/** What large payments to people usually are, so these come first. */
private val likely = listOf("Rent & home", "Family", "Friends & shared costs", Categories.INVESTMENTS)

/** One question at a time about payments the app cannot settle alone. */
@Composable
fun ReviewScreen(onDone: () -> Unit) {
    val store = LocalContext.current.app.store
    val doubts = live { Doubts.of(it.entries(), it.settled()) } ?: return
    var later by remember { mutableStateOf(setOf<String>()) }
    var wrong by remember { mutableStateOf<Doubt?>(null) }
    val left = doubts.filter { it.id !in later }

    BackHandler(wrong != null) { wrong = null }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp)) {
        Row(Modifier.padding(top = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.i_chevron_left, "Back", onClick = onDone)
            Text(if (left.isEmpty()) "" else "${left.size} to check", Modifier.padding(horizontal = 14.dp), style = Type.label, color = pal.soft)
        }
        AnimatedContent(left.firstOrNull(), contentKey = { it?.id }, transitionSpec = { (slideInHorizontally { it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 3 } + fadeOut()) }, label = "review") { d ->
            if (d == null) Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Bubble(Look(R.drawable.i_check, 150f, 0.45f), 84.dp); Spacer(Modifier.height(20.dp))
                Text("Nothing left to check", style = Type.screen); Spacer(Modifier.height(28.dp)); BigButton("Back to home", onClick = onDone)
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Question(d, onAnswer = { answer -> store.settle(d, answer) }, onLabel = { cat -> store.labelAll(d.entries.first(), cat); store.settle(d, "ok") }, onOwn = { store.markOwn(d) }, onBack = { store.cancelOut(d) })
                Row(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)) {
                    Quiet("Something's wrong") { wrong = d }; Quiet("Later") { later = later + d.id }
                }
            }
        }
    }
    wrong?.let { d -> WrongSheet({ wrong = null }) { note -> store.settle(d, "wrong", note); wrong = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Question(d: Doubt, onAnswer: (String) -> Unit, onLabel: (String) -> Unit, onOwn: () -> Unit, onBack: () -> Unit) {
    val e = d.entries.first(); val p = e.parsed
    val total = d.entries.sumOf { it.parsed.amountPaise }
    val times = if (d.entries.size == 1) "1 payment, ${p.time.date().format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))}" else "${d.entries.size} payments"
    when (d) {
        is Doubt.Big -> { Facts("What do you pay this for?", title(e), times, money(total), d.entries); Choices(likely + (Categories.spending - likely.toSet() - Categories.CASH - Categories.UPI), onLabel); Whole("It's my own account", onOwn) }
        is Doubt.Sender -> { Facts("Who is this money from?", title(e), times, "+" + money(total), d.entries); Choices(Categories.income, onLabel); Whole("It's my own account", onOwn) }
        is Doubt.Back -> {
            val b = d.entries[1]
            Facts("Did this money come back?", title(e), if (title(b) == title(e)) "Paid out, then the same amount came in" else "Then the same amount came in from ${title(b)}", money(p.amountPaise), d.entries)
            Spacer(Modifier.height(16.dp)); BigButton("Yes, leave both out", onClick = onBack); Whole("Both are my own accounts", onOwn); Whole("No, not related") { onAnswer("ok") }
        }
        is Doubt.Twice -> {
            Facts("Did you pay this twice?", title(e), "Same amount, minutes apart", money(p.amountPaise) + " each", d.entries)
            Spacer(Modifier.height(16.dp)); BigButton("Yes, two payments") { onAnswer("ok") }; Whole("No, it was one payment") { onAnswer("same") }
        }
        is Doubt.Bill -> {
            val into = p.direction == Direction.IN
            Facts(if (into) "Did you pay this card bill?" else "Is this a card bill?", title(e), if (into) "The card got this money, but no account shows it leaving" else "Money left your account, but no card confirmed it", money(total), d.entries)
            Spacer(Modifier.height(16.dp)); BigButton(if (into) "Yes, from another account" else "Yes, it's a card bill") { onAnswer("ok") }
            if (into) Whole("Someone else paid it") { onAnswer("other") }
        }
    }
}

@Composable
private fun Facts(question: String, name: String, sub: String, amount: String, entries: List<Entry>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).satin(pal).padding(24.dp)) {
        Text(question, style = Type.body)
        Text(name, Modifier.padding(top = 18.dp), style = Type.screen, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(amount, style = Type.title); Text(sub, Modifier.padding(top = 2.dp), style = Type.small, color = pal.ink.copy(alpha = 0.8f))
    }
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.card).padding(vertical = 8.dp)) {
        val top = entries.sortedByDescending { it.parsed.amountPaise }.take(4)
        // The first one shows its text or email straight away; tap the others.
        var open by remember(top.first().id) { mutableStateOf(if (top.size <= 2) top.map { it.id }.toSet() else setOf(top.first().id)) }
        top.forEach { x ->
            Row(Modifier.fillMaxWidth().clickable { open = if (x.id in open) open - x.id else open + x.id }.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Column(Modifier.weight(1f)) { Text(Instant.ofEpochMilli(x.parsed.time).atZone(IST).format(whenFmt), style = Type.small); Text(accountLabel(x.parsed.account), style = Type.small, color = pal.soft) }
                Text((if (x.parsed.direction == Direction.IN) "+" else "") + money(x.parsed.amountPaise), style = Type.amount, color = if (x.parsed.direction == Direction.IN) pal.good else pal.ink)
            }
            if (x.id in open) Origins(x, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp))
        }
        if (entries.size > 4) Text("and ${entries.size - 4} more", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = Type.small, color = pal.soft)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(options: List<String>, onPick: (String) -> Unit) = FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { Chip(it, false, look(it).icon) { onPick(it) } } }

@Composable
private fun Whole(text: String, onClick: () -> Unit) = Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(56.dp).clip(CircleShape).background(pal.card).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Text(text, style = Type.strong) }

@Composable
private fun Quiet(text: String, onClick: () -> Unit) = Text(text, Modifier.clip(CircleShape).clickable(onClick = onClick).padding(16.dp), style = Type.label, color = pal.accent)

@Composable
fun WrongSheet(onClose: () -> Unit, onSend: (String) -> Unit) = Sheet(onClose) {
    var note by remember { mutableStateOf("") }
    Text("What's wrong with it?", style = Type.screen)
    listOf("The amount is wrong", "The name is wrong", "The card or account is wrong", "This never happened", "It's several different things").forEach { t -> Whole(t) { onSend(t) } }
    Field(note, { note = it }, "Or say it in your words", single = false)
    BigButton("Save", enabled = note.isNotBlank()) { onSend(note.trim()) }
}
