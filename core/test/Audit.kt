package app.kharcha.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * Runs the real parser over a phone's SMS inbox and prints a report with private details masked.
 * Input (stdin): adb shell content query --uri content://sms/inbox --projection address:date:body
 * Nothing is written to disk. Names, numbers, links and UPI IDs never reach the output.
 */
fun main(args: Array<String>) {
    val limit = args.firstOrNull()?.toInt() ?: 40
    val source = Source.valueOf(args.getOrNull(1) ?: "SMS")
    val input = System.`in`.readBytes().toString(Charsets.UTF_8).replace("\r\n", "\n")
    val heads = Regex("(?m)^Row: \\d+ address=(.*?), date=(\\d+), body=").findAll(input).toList()
    val msgs = heads.mapIndexed { i, h ->
        val end = heads.getOrNull(i + 1)?.range?.first ?: input.length
        RawMessage(source, h.groupValues[1], "", input.substring(h.range.last + 1, end).trimEnd(), h.groupValues[2].toLong())
    }.sortedBy { it.receivedAt }
    val parser = Parser()
    val raw = msgs.map { it to parser.parse(it) }
    // Merge double alerts the way the app does.
    val book = ArrayList<LedgerEntry>(); var merged = 0
    val all = raw.map { (m, r) ->
        if (r !is ParseResult.Txn) return@map m to r
        val a = Alert(m.source, m.body, m.receivedAt)
        val d = Ledger.findDuplicate(r.parsed, m.source, book.takeLast(400).filter { it.parsed.time > m.receivedAt - 3 * 86_400_000L }, a)
        if (d == null) { book += LedgerEntry(book.size + 1L, r.parsed, setOf(m.source), listOf(a)); m to r }
        else { merged++; book[(d.id - 1).toInt()] = d.copy(parsed = Ledger.merge(d.parsed, r.parsed), alerts = d.alerts + a); m to ParseResult.Ignored("second alert") }
    }
    println("SECOND ALERTS MERGED $merged")
    val mask = Mask(msgs)

    println("MESSAGES ${msgs.size}, from ${msgs.firstOrNull()?.let { month(it.receivedAt) }} to ${msgs.lastOrNull()?.let { month(it.receivedAt) }}")
    all.groupingBy { it.second::class.simpleName }.eachCount().forEach { println("  ${it.key}: ${it.value}") }

    val txns = all.mapNotNull { (m, r) -> (r as? ParseResult.Txn)?.let { m to it.parsed } }
    println("\nPAYMENTS PER MONTH AND BANK")
    txns.groupBy { month(it.first.receivedAt) }.forEach { (k, v) ->
        println("  $k  " + v.groupingBy { "${it.second.account?.bank ?: "?"}/${it.second.account?.type}" }.eachCount().entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" })
    }
    val out = txns.filter { it.second.direction == Direction.OUT && it.second.kind == Kind.NORMAL }
    println("\nOUT: ${out.size}, no payee name: ${out.count { it.second.counterparty == null }}, no category: ${out.count { Categorizer.categorize(it.second, it.first.body) == Categories.UNLABELLED }}, no account number: ${out.count { it.second.account?.last4 == null }}")
    println("KINDS: " + txns.groupingBy { "${it.second.direction} ${it.second.kind}" }.eachCount())

    val money = Regex("(?i)(₹|\\brs\\b|\\brs\\.?\\d|\\binr\\b)")
    val moved = Regex("(?i)\\b(debited|credited|spent|paid|sent|withdrawn|received|deducted|charged|refund\\w*|txn|transaction|transferred|purchase|debit|credit)\\b")

    section("UNCLEAR", all.filter { it.second is ParseResult.Unclear }, mask, limit) { (it as ParseResult.Unclear).reason }
    section("SKIPPED BUT MENTIONS MONEY MOVING", all.filter { it.second is ParseResult.Ignored && money.containsMatchIn(it.first.body) && moved.containsMatchIn(it.first.body) }, mask, limit * 2) { (it as ParseResult.Ignored).reason }
    section("READ AS PAYMENTS", all.filter { it.second is ParseResult.Txn }, mask, limit * 2) {
        val p = (it as ParseResult.Txn).parsed
        "${p.direction} ${p.kind} ${p.account?.bank}/${p.account?.type}${if (p.account?.last4 != null) "" else " no-acct"}${if (p.counterparty != null) "" else " no-name"}${if (p.ref != null) " ref" else ""}${if (p.currency != "INR") " " + p.currency else ""}"
    }
    labels(txns.map { it.second })
    sizes(txns)
    accounts(txns)
    balances(txns)
    twins(all, mask)
    trace(all, "HDFC Bank", mask)
}

private val IST = ZoneId.of("Asia/Kolkata")
private fun month(t: Long) = Instant.ofEpochMilli(t).atZone(IST).let { "%d-%02d".format(it.year, it.monthValue) }

private fun section(title: String, rows: List<Pair<RawMessage, ParseResult>>, mask: Mask, limit: Int, why: (ParseResult) -> String) {
    val groups = rows.groupBy { (m, r) -> Triple(sender(m.sender), why(r), mask.shape(m, r)) }.entries.sortedByDescending { it.value.size }
    println("\n=== $title: ${rows.size} messages, ${groups.size} shapes")
    groups.take(limit).forEach { (k, v) -> println("[${v.size}x, last ${month(v.maxOf { it.first.receivedAt })}] ${k.first} | ${k.second}\n    ${k.third}") }
    if (groups.size > limit) println("... ${groups.size - limit} more shapes")
}

private fun sender(s: String) = if ('@' in s) s.substringAfter('@') else if (s.count { it.isLetter() } < 3) "PHONE NUMBER" else s.uppercase().replace(Regex("^[A-Z]{2}-"), "")

/** "Available balance" in one alert must equal the previous one plus or minus what was read in between. */
private fun balances(txns: List<Pair<RawMessage, Parsed>>) {
    val bal = Regex("(?i)\\b(?:avl|avbl|avail(?:able)?|clr|clear|total|net|a/?c)?\\.?\\s*bal(?:ance)?\\b[^0-9₹]{0,30}?(?:₹|rs\\.?|inr)?\\s*:?\\s*(\\d[\\d,]*\\.\\d{1,2})")
    println("\n=== BALANCE CHECK (does each balance follow from the last?)")
    txns.filter { it.second.account?.type == AccountType.BANK && it.second.currency == "INR" }
        .groupBy { it.second.account!!.bank to "all" }.entries.forEachIndexed { n, (acc, list) ->
            var last: Long? = null; var sum = 0L; var ok = 0; val gaps = ArrayList<String>()
            val seen = HashSet<String>()
            for ((m, p) in list) {
                if (p.ref != null && !seen.add(p.ref + p.direction)) continue
                sum += if (p.direction == Direction.IN) p.amountPaise else -p.amountPaise
                val b = bal.find(m.body)?.groupValues?.get(1)?.replace(",", "")?.toBigDecimal()?.movePointRight(2)?.toLong() ?: continue
                last?.let { val d = b - it - sum; if (abs(d) <= 1) ok++ else gaps += "${month(m.receivedAt)} ${if (d < 0) "money out" else "money in"} ${size(abs(d))}" }
                last = b; sum = 0
            }
            println("  ${acc.first} account #${n + 1}: ${list.size} payments, $ok balances follow, ${gaps.size} gaps")
            gaps.groupingBy { it }.eachCount().entries.toList().takeLast(24).forEach { println("      ${it.key} x${it.value}") }
        }
}

private fun size(p: Long) = when { p < 100_00 -> "under 100"; p <= 500_00 -> "100-500"; p < 5_000_00 -> "500-5000"; else -> "over 5000" }

internal class Mask(all: List<RawMessage>) {
    /** Small words that several unrelated senders use are ordinary language, so they are safe to show. */
    private val common: Set<String> = all.flatMap { m -> word.findAll(greeting.replace(m.body, "~")).map { it.value }.filter { w -> w.all(Char::isLowerCase) }.map { it to sender(m.sender) }.toSet() }
        .distinct().filter { it.second != "PHONE NUMBER" }.groupingBy { it.first }.eachCount().filter { it.value >= 4 }.keys

    fun shape(m: RawMessage, r: ParseResult): String {
        val p = (r as? ParseResult.Txn)?.parsed
        var t = m.body.replace("\n", " / ").replace(Regex("\\s+"), " ")
        t = t.replace(Regex("(?i)\\b(https?://|www\\.)\\S+|\\b[\\w-]+(\\.[\\w-]+)*\\.(com|in|me|ly|co|net|org|app|io|cards|bank)(/\\S*)?\\b"), "\u0001")
        t = t.replace(Regex("[\\w.-]+@([A-Za-z]\\w*)"), "\u0002")
        t = greeting.replace(t, "Dear ~")
        p?.counterparty?.let { n -> t = t.replace(Regex("(?i)" + n.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }.joinToString("[^A-Za-z0-9]+") { Regex.escape(it) }), "\u0003") }
        t = Regex("[A-Za-z0-9]*[A-Za-z][A-Za-z0-9]*").replace(t) { w ->
            val x = w.value; val l = x.lowercase()
            when {
                l in vocab || l in common && x == l -> x
                Regex("(?i)rs\\d+").matches(x) -> "Rs#"
                Regex("(?i)[x]+\\d+").matches(x) -> "XX#"
                else -> "~"
            }
        }
        t = t.replace(Regex("\\d[\\d,]*(\\.\\d+)?"), "#").replace(Regex("~(\\W{0,3}~)+"), "~")
        return t.replace("\u0001", "<LINK>").replace("\u0002", "<UPI>").replace("\u0003", "<NAME>").take(420)
    }

    private companion object {
        val word = Regex("(?<![A-Za-z0-9@.])[A-Za-z]{2,14}(?![A-Za-z0-9@])")
        val greeting = Regex("(?i)\\b(dear|hi|hello|hey)\\b,? +(?!customer|cardholder|card|sir|user|member|upi)[A-Za-z.]+( [A-Z][A-Za-z.]*){0,3}")
        val vocab = """
            a c ac acct account accounts an and any app apps are as at atm auto autopay available avail avl avbl bal balance bank banking bharat bhim bill block blocked
            by call card cardholder cards cash cashback charged charges cheque chq clear clr closing code collect confirm contact cr cc credit credited credits ct curr current cust customer customercare
            date dated day days dear debit debited debits declined deducted deposit deposited dial dispute do done dr dt due e emi enabled ending ends failed fastag fee for forward fraud from fund funds
            dc rent mobile for get gst has have hdfc hdfcbk helpline hours icici id if imps in info inr insufficient int interest is it issued kotak last limit linked lite lmt loan ltd
            made mandate max merchant min minimum mobile money mutual nach neft net netbanking no not now number of on one onecard only or otp our out outstanding overdue p2a p2m p2p pay payable paid
            paytm phonepe payment payments pending pin plan pos processed purchase received recharge ref refno reference refund refunded registered report requested reversal reversed reward rewards rrn rs rtgs rupay
            salary savings sb sbi sbicard scapia federal axis scheduled sent sip slice sms spent standing statement stmt stopped success successful successfully thank thanks the this to toll total towards trf transaction transactions transfer transferred txn txns
            tpin updated upi upto us use used user using utr valid validity value via visa vpa mastercard wallet was we will with withdrawal withdrawn within you your yours yes
            jan feb mar apr may jun jul aug sep oct nov dec am pm ist fi nps ppf fd rd credit-card amt amount alert been be but can call cannot case charge created e-mandate
            first idfc rbl indusind amex jupiter niyo cred google amazon bajaj finserv lazypay simpl zerodha groww epfo epf uan nsdl cdsl nse bse irctc lic tax tds insurance premium policy
            state union canara baroda punjab national small finance ltd limited india ready
        """.trim().split(Regex("\\s+")).toSet()
    }
}
