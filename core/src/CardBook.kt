package app.kharcha.core

import java.time.*

/** One card or account, with everything the "By card" page shows about it. Cards sharing a name count as one. */
class CardPage(
    val name: String, val account: Account, val isCard: Boolean,
    /** Spending per month, oldest first; the last one is the current month. */
    val months: List<Pair<YearMonth, Long>>,
    val categories: List<Actual.Line>, val places: List<Actual.Line>, val entries: List<Entry>,
    val cashback: Actual.Line,
    /** Fees, interest and tax, less anything the bank gave back. */
    val fees: Actual.Line,
    val bill: BillState?,
    /** When the last known bill was due, if the bank has sent none since. An old bill is not shown as if it were open. */
    val silentSince: LocalDate?,
) {
    val thisMonth: Long get() = months.last().second
    val total: Long get() = months.sumOf { it.second }
}

class BillState(
    val bill: Bill, val paid: Actual.Line, val since: Actual.Line,
    /** While a new bill is only a guess: what was paid for the one before, which is exact. */
    val lastPaid: Actual.Line? = null,
) {
    val left: Long get() = maxOf(0, bill.totalPaise - paid.amount)
    /** Banks round to the rupee. An estimate is never called settled. */
    val settled: Boolean get() = !bill.estimated && left <= 100
}

object CardBook {
    private val IST = ZoneId.of("Asia/Kolkata")
    /**
     * Everything charged in the billing month, less what came back. Payments reach an HDFC bill until about 25 days before
     * it is due: checked against five real bills, that came within 0 to 11%, with one 32% off. So it is only a guide.
     */
    private fun estimate(b: Bill, others: List<Bill>, pool: List<Entry>): Bill {
        fun Long.day() = Instant.ofEpochMilli(this).atZone(IST).toLocalDate()
        val gaps = others.filter { !it.estimated }.map { java.time.temporal.ChronoUnit.DAYS.between(it.sentAt.day(), it.due) }.sorted()
        val due = b.sentAt.day().plusDays(if (gaps.isEmpty()) 18 else gaps[gaps.size / 2])
        val close = due.minusDays(25); val before = close.minusMonths(1)
        val total = pool.filter { val d = it.parsed.time.day(); d.isAfter(before) && !d.isAfter(close) && it.parsed.currency == "INR" && it.parsed.kind != Kind.CARD_BILL }
            .sumOf { if (it.parsed.direction == Direction.OUT) it.parsed.amountPaise else -it.parsed.amountPaise }
        return b.copy(totalPaise = maxOf(0, total), due = due)
    }

    private fun Entry.month(): YearMonth = YearMonth.from(Instant.ofEpochMilli(parsed.time).atZone(IST))

    fun of(all: List<Entry>, bills: List<Bill>, today: LocalDate): List<CardPage> {
        val now = YearMonth.from(today); val span = (11L downTo 0L).map(now::minusMonths)
        val year = all.filter { it.parsed.account != null && it.parsed.account.type != AccountType.CASH && it.parsed.currency == "INR" && !it.month().isBefore(span.first()) }
        return year.groupBy { accountLabel(it.parsed.account) }.mapNotNull { (name, l) ->
            val spent = l.filter { it.counted && it.parsed.direction == Direction.OUT && it.category != Categories.INVESTMENTS }
            if (spent.isEmpty()) return@mapNotNull null
            fun lines(key: (Entry) -> String) = spent.groupBy(key).map { (k, v) -> Actual.Line(k, v.sumOf { it.parsed.amountPaise }, v) }.sortedByDescending { it.amount }
            val account = l.maxBy { it.parsed.time }.parsed.account!!
            val back = l.filter { it.parsed.direction == Direction.IN && it.parsed.kind == Kind.NORMAL && it.category == "Cashback" }
            val cost = l.filter { it.counted && it.category == Categories.FEES }.sortedBy { it.parsed.time }
            // A bill names the card by number, or only the bank when it has a single card there.
            val mine = bills.filter { b -> l.any { (it.parsed.account!!.bank == b.account.bank || b.account.bank == "Scapia" && it.parsed.account!!.bank.orEmpty().startsWith("Scapia")) && it.parsed.account!!.type == AccountType.CREDIT_CARD && (b.account.last4 == null || it.parsed.account.last4 == b.account.last4) } }
            // A real figure for the same month beats an estimate.
            val known = mine.filter { b -> !b.estimated || mine.none { !it.estimated && kotlin.math.abs(it.sentAt - b.sentAt) < 12 * 86_400_000L } }
            val latest = known.maxByOrNull { it.due }
            val old = latest != null && latest.due.isBefore(today.minusDays(40))
            val bill = latest?.takeIf { !old }?.let { found ->
                // Both Scapia cards share one bill, and its payments do not say which card.
                val pool = if (found.account.bank == "Scapia") all.filter { it.parsed.account?.bank.orEmpty().startsWith("Scapia") } else l
                fun paidIn(from: Long, to: Long) = pool.filter { it.parsed.direction == Direction.IN && it.parsed.kind == Kind.CARD_BILL && it.parsed.time > from && it.parsed.time <= to }
                // HDFC texts once the bill is settled, and on every bill checked that amount was the bill itself.
                val settledBy = if (found.estimated) paidIn(found.sentAt, Long.MAX_VALUE) else emptyList()
                val guess = if (found.estimated) estimate(found, mine, pool) else found
                val b = if (settledBy.isEmpty()) guess else guess.copy(totalPaise = settledBy.sumOf { it.parsed.amountPaise }, estimated = false)
                val earlier = if (b.estimated) paidIn(b.sentAt - 45L * 86_400_000, b.sentAt).maxByOrNull { it.parsed.time } else null
                val paid = pool.filter { it.parsed.direction == Direction.IN && it.parsed.kind == Kind.CARD_BILL && it.parsed.time > b.sentAt }
                val since = pool.filter { it.counted && it.parsed.direction == Direction.OUT && it.parsed.time > b.sentAt }
                BillState(b, Actual.Line("Paid towards this bill", paid.sumOf { it.parsed.amountPaise }, paid), Actual.Line("Spent since this bill", since.sumOf { it.parsed.amountPaise }, since),
                    earlier?.let { Actual.Line("Last bill, paid", it.parsed.amountPaise, listOf(it)) })
            }
            CardPage(
                name, account, account.type == AccountType.CREDIT_CARD, span.map { m -> m to spent.filter { it.month() == m }.sumOf { it.parsed.amountPaise } },
                lines { it.category }, lines { it.parsed.counterparty ?: it.parsed.vpa ?: "Unknown payee" }, spent,
                Actual.Line("Cashback", back.sumOf { it.parsed.amountPaise }, back), Actual.Line("Fees and interest", cost.sumOf { if (it.parsed.direction == Direction.OUT) it.parsed.amountPaise else -it.parsed.amountPaise }, cost), bill, if (old) latest.due else null,
            )
        }.sortedByDescending { it.total }
    }
}
