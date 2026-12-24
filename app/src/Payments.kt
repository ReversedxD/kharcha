package app.kharcha

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kharcha.core.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Sort(val label: String) { NEWEST("Newest"), OLDEST("Oldest"), LARGEST("Largest"), SMALLEST("Smallest"), NAME("Name") }
private enum class Type2(val label: String) { ALL("In and out"), OUT("Money out"), IN("Money in"), SKIPPED("Not counted") }

private fun fmt(p: String) = DateTimeFormatter.ofPattern(p, Locale.ENGLISH)
private val dayFmt = fmt("EEEE d MMMM"); private val shortFmt = fmt("d MMM"); private val timeFmt = fmt("h:mm a")

@Composable
fun PaymentsScreen(month: YearMonth, onMonth: (YearMonth) -> Unit, filter: Filter, onFilter: (Filter) -> Unit, onEdit: (Entry) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(Sort.NEWEST) }
    var type by rememberSaveable { mutableStateOf(Type2.ALL) }
    val all = live(month) { it.entries(month.start(), month.plusMonths(1).start()) } ?: return
    val latest = YearMonth.now(IST)

    val list = remember(all, query, sort, type, filter) {
        all.filter { e ->
            val p = e.parsed
            (filter.category == null || e.category == filter.category && e.counted) && (filter.account == null || accountLabel(p.account) == filter.account) &&
                when (type) {
                    Type2.ALL -> true
                    Type2.OUT -> e.counted && p.direction == Direction.OUT
                    Type2.IN -> e.counted && p.direction == Direction.IN
                    Type2.SKIPPED -> !e.counted
                } &&
                (query.isBlank() || listOfNotNull(title(e), p.vpa, e.note, e.category, p.ref, money(p.amountPaise).replace(",", "")).any { it.contains(query.trim().replace(",", ""), ignoreCase = true) })
        }.let { l ->
            when (sort) {
                Sort.NEWEST -> l.sortedByDescending { it.parsed.time }
                Sort.OLDEST -> l.sortedBy { it.parsed.time }
                Sort.LARGEST -> l.sortedByDescending { it.parsed.amountPaise }
                Sort.SMALLEST -> l.sortedBy { it.parsed.amountPaise }
                Sort.NAME -> l.sortedBy { title(it).lowercase() }
            }
        }
    }
    val byDate = sort == Sort.NEWEST || sort == Sort.OLDEST

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 150.dp)) {
        item {
            Row(Modifier.statusBarsPadding().padding(top = 10.dp, bottom = 14.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(month.label(), Modifier.weight(1f).semantics { heading() }, style = Type.screen, maxLines = 1)
                RoundButton(R.drawable.i_chevron_left, "Previous month") { onMonth(month.minusMonths(1)) }; Spacer(Modifier.width(8.dp))
                RoundButton(R.drawable.i_chevron_right, "Next month", enabled = month < latest) { onMonth(month.plusMonths(1)) }
            }
        }
        item { Field(query, { query = it }, "Search name, note or amount", icon = R.drawable.i_search) }
        item {
            Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker(sort.label, sort != Sort.NEWEST, Sort.entries.map { it.label }) { i -> sort = Sort.entries[i!!] }
                Picker(type.label, type != Type2.ALL, Type2.entries.map { it.label }) { i -> type = Type2.entries[i!!] }
                val cats = all.filter { it.counted }.map { it.category }.distinct().sorted()
                Picker(filter.category ?: "Category", filter.category != null, cats, "All categories") { onFilter(filter.copy(category = it?.let(cats::get))) }
                val accs = all.map { accountLabel(it.parsed.account) }.distinct().sorted()
                Picker(filter.account ?: "Account", filter.account != null, accs, "All accounts") { onFilter(filter.copy(account = it?.let(accs::get))) }
            }
        }
        item {
            // The same sums as Home, so the two screens always agree.
            val totals = remember(list) { Summary.of(list) { 0 } }
            val only = filter.category?.takeIf { filter.account == null && type == Type2.ALL && query.isBlank() }
            val spent = if (only != null) remember(all, only) { Summary.of(all) { 0 }.byCategory.toMap()[only] ?: 0L } else totals.spent
            val sums = listOfNotNull("${money(spent, decimals = false)} spent".takeIf { spent != 0L }, "${money(totals.income, decimals = false)} in".takeIf { totals.income != 0L }, "${money(totals.invested, decimals = false)} invested".takeIf { totals.invested != 0L })
            Text((listOf("${list.size} ${if (list.size == 1) "payment" else "payments"}") + sums).joinToString("  ·  "), Modifier.padding(start = 6.dp, top = 16.dp, bottom = 4.dp), style = Type.small, color = pal.soft)
        }
        if (list.isEmpty()) item { Text("Nothing matches in ${month.label()}.", Modifier.padding(horizontal = 6.dp, vertical = 24.dp), color = pal.soft) }
        if (byDate) list.groupBy { it.parsed.time.date() }.forEach { (d, es) ->
            item(key = "$d") {
                Column {
                    Row(Modifier.padding(start = 6.dp, end = 6.dp, top = 20.dp, bottom = 9.dp)) {
                        val today = LocalDate.now(IST)
                        Text(if (d == today) "Today" else if (d == today.minusDays(1)) "Yesterday" else d.format(dayFmt), Modifier.weight(1f).semantics { heading() }, style = Type.label)
                        val out = remember(es) { Summary.of(es) { 0 }.spent }
                        if (out > 0 && es.size > 1) Text(money(out, decimals = false), style = Type.label.copy(fontFeatureSettings = "tnum"), color = pal.soft)
                    }
                    Panel { es.forEach { EntryRow(it, false) { onEdit(it) } } }
                }
            }
        } else items(list.chunked(12), key = { it.first().id }) { part ->
            Panel(Modifier.padding(top = 10.dp)) { part.forEach { EntryRow(it, true) { onEdit(it) } } }
        }
    }
}

@Composable
private fun Picker(label: String, active: Boolean, options: List<String>, clear: String? = null, onPick: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Chip(label, active, trailing = R.drawable.i_chevron_down) { open = true }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(22.dp), containerColor = pal.card) {
            if (clear != null) DropdownMenuItem({ Text(clear) }, { open = false; onPick(null) })
            options.forEachIndexed { i, o -> DropdownMenuItem({ Text(o) }, { open = false; onPick(i) }) }
        }
    }
}

@Composable
fun EntryRow(e: Entry, showDate: Boolean, onClick: () -> Unit) {
    val p = e.parsed
    val at = Instant.ofEpochMilli(p.time).atZone(IST)
    val what = when (p.kind) {
        Kind.CARD_BILL -> "Card bill, not counted"
        Kind.SELF_TRANSFER -> "Own transfer, not counted"
        Kind.FOR_OTHERS -> if (p.direction == Direction.OUT) "For someone else, not counted" else "Paid back to you, not counted"
        Kind.RETURNED -> "Money returned, not counted"
        Kind.REFUND -> "Refund"
        else -> e.category
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Bubble(look(e)); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title(e), maxLines = 1, overflow = TextOverflow.Ellipsis, style = Type.strong)
            Text("${if (showDate) at.format(shortFmt) else at.format(timeFmt)}  ·  $what", maxLines = 1, overflow = TextOverflow.Ellipsis, style = Type.small, color = pal.soft)
        }
        Spacer(Modifier.width(12.dp))
        val into = p.direction == Direction.IN
        Text((if (into) "+" else "") + money(p.amountPaise, p.currency), style = Type.amount, color = if (!e.counted) pal.soft else if (into) pal.good else pal.ink)
    }
}

fun title(e: Entry): String = e.parsed.counterparty ?: e.parsed.vpa?.let { if (it.startsWith("*")) "UPI ID ending " + it.drop(1) else it } ?: when {
    e.parsed.account?.type == AccountType.CASH -> "Cash"
    e.parsed.kind == Kind.CASH_WITHDRAWAL -> "Cash from ATM"
    e.parsed.kind == Kind.CARD_BILL -> "Card bill payment"
    e.parsed.direction == Direction.IN -> "Money received"
    else -> "Unknown payee"
}

// ---------- labelling ----------

/** One payee at a time: tap a category and the next one slides in. */
@Composable
fun LabelScreen(onDone: () -> Unit) {
    val store = LocalContext.current.app.store
    val q = live { LabelQueue.of(it.entries()) } ?: return
    val unclear = live { it.unclear() } ?: return
    var skipped by remember { mutableStateOf(setOf<Long>()) }
    var done by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf<Unclear?>(null) }
    val left = q.payees.filter { it.first().id !in skipped }
    val hazy = unclear.filter { -it.id !in skipped }
    val small = q.small.takeIf { it.isNotEmpty() && 0L !in skipped }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)) {
        Row(Modifier.padding(top = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.i_chevron_left, "Back", onClick = onDone)
            val n = left.size + hazy.size + if (small != null) 1 else 0
            Text(if (n == 0) "" else "$n left", Modifier.weight(1f).padding(horizontal = 14.dp), style = Type.label, color = pal.soft)
        }
        val u = hazy.firstOrNull(); val g = left.firstOrNull()
        val step: Any? = u?.id?.let { "u$it" } ?: g?.first()?.id ?: small?.let { "small" }
        androidx.compose.animation.AnimatedContent(step, transitionSpec = {
            (androidx.compose.animation.slideInHorizontally { it / 3 } + androidx.compose.animation.fadeIn()) togetherWith (androidx.compose.animation.slideOutHorizontally { -it / 3 } + androidx.compose.animation.fadeOut())
        }, label = "deck") { s ->
            when {
                s == null -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Bubble(Look(R.drawable.i_check, 150f, 0.45f), 84.dp); Spacer(Modifier.height(20.dp))
                    Text("All sorted", style = Type.screen); Text("New shops the app doesn't know will wait for you here.", Modifier.padding(top = 6.dp, bottom = 28.dp), color = pal.soft)
                    BigButton("Back to home", onClick = onDone)
                }
                s == "small" -> small?.let { l ->
                    Card2("Small one-offs", "${l.size} payments to places you've paid once or twice", money(l.filter { it.parsed.currency == "INR" }.sumOf { it.parsed.amountPaise }, decimals = false), l.take(3).joinToString { title(it) } + if (l.size > 3) " and more" else "",
                        Categories.spending, "Leave them", { skipped = skipped + 0L }) { cat -> store.labelOnly(l.map { it.id }, cat); done++ }
                }
                s is String -> remember(s) { unclear.firstOrNull { "u${it.id}" == s } }?.let { m ->
                    Column {
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).satin(pal).padding(24.dp)) { Text("Is this a payment?", style = Type.title); Text(m.text.take(420), Modifier.padding(top = 10.dp), style = Type.small) }
                        Spacer(Modifier.height(16.dp)); BigButton("Yes, add it") { adding = m }
                        Text("No, ignore it", Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).clip(CircleShape).clickable { store.dismissUnclear(m.id) }.padding(16.dp), style = Type.label, color = pal.accent)
                    }
                }
                else -> remember(s) { q.payees.firstOrNull { it.first().id == s } }?.let { p ->
                    val e = p.first()
                    val into = e.parsed.direction == Direction.IN
                    Card2(title(e), (if (p.size == 1) "1 payment" else "${p.size} payments") + ", " + (if (p.size == 1) "" else "last on ") + e.parsed.time.date().format(shortFmt),
                        (if (into) "+" else "") + money(p.sumOf { it.parsed.amountPaise }, e.parsed.currency), accountLabel(e.parsed.account), categoriesFor(e.parsed.direction, e.parsed.kind), "Skip", { skipped = skipped + e.id }, e) { cat -> store.labelAll(e, cat); done++ }
                }
            }
        }
    }
    adding?.let { AddSheet(it) { adding = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Card2(name: String, sub: String, amount: String, foot: String, cats: List<String>, skip: String, onSkip: () -> Unit, proof: Entry? = null, onPick: (String) -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).satin(pal).padding(24.dp)) {
        Text(name, style = Type.screen, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(sub, Modifier.padding(top = 4.dp), style = Type.body); Spacer(Modifier.height(30.dp))
        Text(amount, style = Type.screen); Text(foot, style = Type.small, color = pal.ink.copy(alpha = 0.78f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (proof != null) Origins(proof, Modifier.padding(top = 12.dp))
    FlowRow(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { cats.filter { it != Categories.CASH }.forEach { c -> Chip(c, false, look(c).icon) { onPick(c) } } }
    Text(skip, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 10.dp).clip(CircleShape).clickable(onClick = onSkip).padding(16.dp), style = Type.label, color = pal.accent)
}

fun categoriesFor(d: Direction, k: Kind = Kind.NORMAL) = if (d == Direction.OUT || k == Kind.REFUND) Categories.spending else Categories.income

// ---------- sheets ----------

private fun paise(s: String): Long? = Regex("^\\d{1,9}(\\.\\d{1,2})?$").matchEntire(s.trim().replace(",", ""))?.value?.toBigDecimal()?.movePointRight(2)?.toLong()?.takeIf { it > 0 }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryChips(options: List<String>, selected: String, onPick: (String) -> Unit) {
    val focus = LocalFocusManager.current // closes the keyboard, which would cover the button below
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { Chip(it, it == selected, look(it).icon) { focus.clearFocus(); onPick(it) } } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = pal.bg, contentColor = pal.ink, shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditSheet(e: Entry, onClose: () -> Unit) {
    val store = LocalContext.current.app.store
    val p = e.parsed
    var name by remember { mutableStateOf(p.counterparty.orEmpty()) }
    var category by remember { mutableStateOf(e.category) }
    var kind by remember { mutableStateOf(p.kind) }
    val counted = kind.counted
    var note by remember { mutableStateOf(e.note) }
    var all by remember { mutableStateOf(e.key != null && p.kind != Kind.FOR_OTHERS && p.kind != Kind.RETURNED) }
    var rupees by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val foreign = p.currency != "INR"
    if (wrong) { WrongSheet({ wrong = false }) { store.flag(e, it); onClose() }; return }

    Sheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Bubble(look(e), 56.dp); Spacer(Modifier.width(16.dp))
            Column {
                Text((if (p.direction == Direction.IN) "+" else "") + money(p.amountPaise, p.currency), style = Type.screen)
                Text(accountLabel(p.account), color = pal.soft); Text(Instant.ofEpochMilli(p.time).atZone(IST).format(fmt("d MMM yyyy, h:mm a")), style = Type.small, color = pal.soft)
            }
        }
        Origins(e)
        if (foreign) Field(rupees, { rupees = it }, "Amount in ₹, to add it to your totals", error = rupees.isNotEmpty() && paise(rupees) == null, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Field(name, { name = it }, "Name")
        // What it was decides whether it counts. Lending and money coming back are usually one-offs, so those start without a rule.
        val kinds = if (p.direction == Direction.OUT) listOf((if (p.kind == Kind.CASH_WITHDRAWAL) p.kind else Kind.NORMAL) to "Spending", Kind.FOR_OTHERS to "For someone else", Kind.CARD_BILL to "Card bill", Kind.SELF_TRANSFER to "My own account")
            else listOf(Kind.NORMAL to "Income", Kind.REFUND to "Refund", Kind.FOR_OTHERS to "Paid back to me", Kind.RETURNED to "Money returned", Kind.SELF_TRANSFER to "My own account") + if (p.account?.type == AccountType.CREDIT_CARD) listOf(Kind.CARD_BILL to "Card bill") else emptyList()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { kinds.forEach { (k, n) -> Chip(n, kind == k) { kind = k; if (k == Kind.FOR_OTHERS || k == Kind.RETURNED) all = false } } }
        if (!counted) Text("Not counted in your totals.", style = Type.small, color = pal.soft)
        if (counted) {
            CategoryChips(categoriesFor(p.direction, p.kind), category) { category = it }
        }
        run {
            if (e.key != null) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).toggleable(all, role = Role.Checkbox) { all = it }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(if (all) pal.strong else pal.sunk), contentAlignment = Alignment.Center) { if (all) Glyph(R.drawable.i_check, null, size = 16.dp, tint = pal.onStrong) }
                Text("Same for every payment ${if (p.direction == Direction.OUT) "to" else "from"} ${title(e)}", Modifier.padding(start = 12.dp))
            }
        }
        Field(note, { note = it }, "Note", single = false)
        BigButton("Save", enabled = rupees.isEmpty() || paise(rupees) != null) {
            store.edit(e, name, category, kind, note, if (foreign) paise(rupees) else null, all)
            onClose()
        }
        Text("Something's wrong with this", Modifier.align(Alignment.CenterHorizontally).clip(CircleShape).clickable { wrong = true }.padding(14.dp), style = Type.label, color = pal.accent)
        Text(if (confirm) "Tap again to remove it" else "Remove this payment", Modifier.align(Alignment.CenterHorizontally).clip(CircleShape).clickable { if (confirm) { store.setHidden(e.id, true); onClose() } else confirm = true }.padding(14.dp), style = Type.label, color = pal.bad)
        val facts = listOfNotNull(p.vpa?.let { "UPI ID" to it }, p.ref?.let { "Reference" to it })
        if (facts.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.card).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            facts.forEach { (k, v) -> Column { Text(k, style = Type.small, color = pal.soft); Text(v) } }
        }
    }
}

@Composable
fun AddSheet(from: Unclear?, onClose: () -> Unit) {
    val store = LocalContext.current.app.store
    var amount by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var incoming by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf(if (from == null) "Food & dining" else "Other") }
    var daysAgo by remember { mutableIntStateOf(0) }

    Sheet(onClose) {
        Text(if (from == null) "Add cash" else "Add this payment", style = Type.screen)
        if (from != null) Text(from.text, style = Type.small, color = pal.soft)
        Field(amount, { amount = it }, "Amount in ₹", error = amount.isNotEmpty() && paise(amount) == null, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Field(name, { name = it }, "What was it? (optional)")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Paid", !incoming) { incoming = false; category = "Food & dining" }
            Chip("Received", incoming) { incoming = true; category = "Other income" }
            if (from == null) listOf("Today", "Yesterday").forEachIndexed { i, t -> Chip(t, daysAgo == i) { daysAgo = i } }
        }
        CategoryChips(categoriesFor(if (incoming) Direction.IN else Direction.OUT).filter { it != Categories.CASH && it != Categories.UPI }, category) { category = it }
        BigButton("Add", enabled = paise(amount) != null) {
            store.addManual(paise(amount)!!, name, category, if (incoming) Direction.IN else Direction.OUT, from?.time ?: (System.currentTimeMillis() - daysAgo * DAY_MS), cash = from == null, unclearId = from?.id)
            onClose()
        }
    }
}
