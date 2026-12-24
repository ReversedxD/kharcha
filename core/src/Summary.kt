package app.kharcha.core

/** A stored transaction, as the screens see it. */
data class Entry(
    val id: Long,
    val parsed: Parsed,
    val category: String,
    val note: String,
    val sources: Set<Source>,
) {
    /** Worked out once: screens group thousands of payments by it. */
    val key: String? by lazy(LazyThreadSafetyMode.PUBLICATION) { TextTools.merchantKey(parsed.vpa, parsed.counterparty) }
    val needsLabel: Boolean get() = category == Categories.UNLABELLED && counted
    /** Card bills, own transfers and money that passed through are neither spending nor income. */
    val counted: Boolean get() = parsed.kind.counted
}

data class Summary(
    val spent: Long,
    val income: Long,
    val refunds: Long,
    /** Spending per category after refunds, largest first. Adds up to [spent]. */
    val byCategory: List<Pair<String, Long>>,
    /** Spending per account before refunds, largest first. */
    val byAccount: List<Pair<String, Long>>,
    /** Spending per day before refunds. */
    val byDay: Map<Int, Long>,
    val cardBills: Long,
    val transfers: Long,
    val invested: Long,
    val forOthers: Long,
    val paidBack: Long,
    /** Payments in other currencies, which are not in the totals. */
    val foreign: List<Entry>,
) {
    companion object {
        fun of(entries: List<Entry>, dayOf: (Long) -> Int): Summary {
            val inr = entries.filter { it.parsed.currency == "INR" }
            val counted = inr.filter { it.counted }
            val cat = LinkedHashMap<String, Long>()
            val acc = LinkedHashMap<String, Long>()
            val day = HashMap<Int, Long>()
            var income = 0L; var refunds = 0L; var invested = 0L

            // Cash taken from an ATM counts as spent. Cash payments added by hand come out of that amount first,
            // so logging a Rs 200 auto ride does not count the same notes twice.
            var loggedCash = counted.filter { it.isCashSpend }.sumOf { it.parsed.amountPaise }

            for (e in counted.sortedBy { it.parsed.time }) {
                val p = e.parsed
                if (p.kind == Kind.REFUND) {
                    refunds += p.amountPaise
                    cat.merge(e.category, -p.amountPaise, Long::plus)
                    continue
                }
                if (p.direction == Direction.IN) { income += p.amountPaise; continue }
                if (e.category == Categories.INVESTMENTS) { invested += p.amountPaise; continue }
                var amt = p.amountPaise
                if (p.kind == Kind.CASH_WITHDRAWAL) { val used = minOf(loggedCash, amt); loggedCash -= used; amt -= used }
                if (amt == 0L) continue
                cat.merge(e.category, amt, Long::plus)
                acc.merge(accountLabel(p.account), amt, Long::plus)
                day.merge(dayOf(p.time), amt, Long::plus)
            }
            fun outOf(k: Kind) = inr.filter { it.parsed.kind == k }.let { l ->
                // Both legs may be known; count the transfer once.
                maxOf(l.filter { it.parsed.direction == Direction.OUT }.sumOf { it.parsed.amountPaise }, l.filter { it.parsed.direction == Direction.IN }.sumOf { it.parsed.amountPaise })
            }
            return Summary(
                spent = cat.values.sum(), income = income, refunds = refunds,
                byCategory = cat.toList().filter { it.second != 0L }.sortedByDescending { it.second },
                byAccount = acc.toList().sortedByDescending { it.second },
                byDay = day, cardBills = outOf(Kind.CARD_BILL), transfers = outOf(Kind.SELF_TRANSFER), invested = invested,
                forOthers = inr.filter { it.parsed.kind == Kind.FOR_OTHERS && it.parsed.direction == Direction.OUT }.sumOf { it.parsed.amountPaise },
                paidBack = inr.filter { it.parsed.kind == Kind.FOR_OTHERS && it.parsed.direction == Direction.IN }.sumOf { it.parsed.amountPaise },
                foreign = entries.filter { it.parsed.currency != "INR" && it.counted },
            )
        }

        private val Entry.isCashSpend get() = parsed.direction == Direction.OUT && parsed.kind == Kind.NORMAL && parsed.account?.type == AccountType.CASH
    }
}

/** The names the owner gave their cards and accounts. Two numbers with one name count as one card, as after a replacement. */
object Cards {
    @Volatile var names: Map<String, String> = emptyMap()
    fun key(a: Account) = "${a.bank}|${a.type}|${a.last4 ?: ""}"
}

fun accountLabel(a: Account?): String = when {
    a == null -> "Unknown account"
    Cards.names[Cards.key(a)] != null -> Cards.names.getValue(Cards.key(a))
    a.type == AccountType.CASH -> "Cash"
    else -> listOfNotNull(a.bank ?: "Bank", if (a.type == AccountType.CREDIT_CARD && a.bank != "SBI Card") "card" else null, a.last4).joinToString(" ")
}

/** 12345678 paise to "₹1,23,456.78", with Indian digit grouping. */
fun money(paise: Long, currency: String = "INR", decimals: Boolean = paise % 100 != 0L): String {
    val neg = paise < 0
    val abs = kotlin.math.abs(paise)
    val rupees = (if (decimals) abs / 100 else (abs + 50) / 100).toString()
    val grouped = if (rupees.length <= 3) rupees else {
        val head = rupees.dropLast(3)
        val first = head.length % 2
        (listOf(head.take(first)) + head.drop(first).chunked(2)).filter { it.isNotEmpty() }.joinToString(",") + "," + rupees.takeLast(3)
    }
    val frac = if (decimals) "." + (abs % 100).toString().padStart(2, '0') else ""
    return (if (neg) "-" else "") + (if (currency == "INR") "₹" else "$currency ") + grouped + frac
}

/** Splits unlabelled payments into payees worth a tap and small one-offs that can share a single one. */
class LabelQueue(val payees: List<List<Entry>>, val small: List<Entry>) {
    companion object {
        fun of(entries: List<Entry>): LabelQueue {
            val groups = entries.filter(Entry::needsLabel).groupBy { (it.key ?: "#${it.id}") + it.parsed.direction }.values
            val (worth, rest) = groups.partition { g -> g.size >= 3 || g.sumOf { it.parsed.amountPaise } >= 1000_00 || g.any { it.parsed.currency != "INR" } }
            return LabelQueue(worth.sortedByDescending { g -> g.sumOf { it.parsed.amountPaise } }, rest.flatten().sortedByDescending { it.parsed.time })
        }
    }
}
