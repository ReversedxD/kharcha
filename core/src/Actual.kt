package app.kharcha.core

/** What was really spent and really received, and every step from the raw totals to those two figures. */
class Actual(val out: Side, val into: Side, val invested: Long) {
    class Line(val name: String, val amount: Long, val entries: List<Entry> = emptyList())
    /** [raw] minus every line in [less] is [actual]. */
    class Side(val raw: Long, val less: List<Line>, val actual: Long, val made: List<Line>)

    val kept: Long get() = into.actual - out.actual

    companion object {
        fun of(entries: List<Entry>): Actual {
            val inr = entries.filter { it.parsed.currency == "INR" }
            val s = Summary.of(inr) { 0 }
            fun sum(d: Direction, vararg k: Kind) = inr.filter { it.parsed.direction == d && it.parsed.kind in k }.sumOf { it.parsed.amountPaise }
            fun side(raw: Long, actual: Long, made: List<Line>, vararg less: Line) = Side(raw, less.filter { it.amount != 0L }, actual, made)
            fun line(name: String, amount: Long, pick: (Entry) -> Boolean) = Line(name, amount, inr.filter(pick))
            fun kind(name: String, d: Direction, k: Kind) = line(name, sum(d, k)) { it.parsed.direction == d && it.parsed.kind == k }

            val o = Direction.OUT; val i = Direction.IN
            val rawOut = inr.filter { it.parsed.direction == o }.sumOf { it.parsed.amountPaise }
            val rawIn = inr.filter { it.parsed.direction == i }.sumOf { it.parsed.amountPaise }
            val bills = sum(o, Kind.CARD_BILL); val own = sum(o, Kind.SELF_TRANSFER); val others = sum(o, Kind.FOR_OTHERS)
            // Cash paid by hand comes out of cash already counted at the ATM.
            val cash = rawOut - bills - own - others - s.refunds - s.invested - s.spent
            val out = side(rawOut, s.spent, s.byCategory.filter { it.second > 0 }.map { Line(it.first, it.second) },
                kind("Card bills", o, Kind.CARD_BILL), kind("Moved to your own accounts", o, Kind.SELF_TRANSFER), kind("Paid for others", o, Kind.FOR_OTHERS), kind("Refunds", i, Kind.REFUND),
                line("Invested", s.invested) { it.parsed.direction == o && it.parsed.kind == Kind.NORMAL && it.category == Categories.INVESTMENTS },
                line("Cash already counted at the ATM", cash) { it.parsed.direction == o && it.parsed.account?.type == AccountType.CASH })
            val made = inr.filter { it.counted && it.parsed.direction == i && it.parsed.kind != Kind.REFUND }.groupBy { it.category }
                .map { (k, l) -> Line(if (k in Categories.income) k else "Not labelled", l.sumOf { it.parsed.amountPaise }, l) }.groupBy { it.name }.map { (k, l) -> Line(k, l.sumOf { it.amount }, l.flatMap { it.entries }) }.sortedByDescending { it.amount }
            val into = side(rawIn, s.income, made,
                kind("Card bills your cards received", i, Kind.CARD_BILL), kind("Moved from your own accounts", i, Kind.SELF_TRANSFER), kind("Paid back to you", i, Kind.FOR_OTHERS), kind("Refunds", i, Kind.REFUND), kind("Money returned", i, Kind.RETURNED))
            return Actual(out, into, s.invested)
        }
    }
}
