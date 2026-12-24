package app.kharcha.core

import java.time.*
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Sorts a year of spending into payments that repeat on a schedule, places paid often without one, large one-offs,
 * and everything else. Every payment lands in exactly one group, so the four add up to the total.
 */
class Patterns(
    val repeating: List<Repeat>, val stopped: List<Repeat>, val regulars: List<Regular>, val oneOffs: List<Entry>, val rest: List<Entry>,
    /** Spending per month, oldest first: ordinary and one-off. */
    val months: List<MonthSplit>,
) {
    enum class Every(val word: String, val days: Int, val perMonth: Double) { WEEK("week", 7, 52 / 12.0), MONTH("month", 30, 1.0), QUARTER("3 months", 91, 1 / 3.0) }

    class Repeat(val entries: List<Entry>, val every: Every, val usual: Long, val next: LocalDate, val changedBy: Long, val fixed: Boolean) {
        val last: Entry get() = entries.last()
        val inRupees: Boolean get() = last.parsed.currency == "INR"
        val monthly: Long get() = (usual * every.perMonth).toLong()
    }

    /** [monthly] is the average since the first payment, or over the whole period if that is longer ago. */
    class Regular(val entries: List<Entry>, val monthly: Long, val usual: Long, val byMonth: List<Long>)

    class MonthSplit(val month: YearMonth, val ordinary: Long, val oneOff: Long)

    val monthlyCost: Long get() = repeating.filter { it.inRupees }.sumOf { it.monthly }
    /** The middle month once one-offs are left out. The current, unfinished month is not used. */
    val usualMonth: Long get() = months.dropLast(1).map { it.ordinary }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }

    companion object {
        private val IST = ZoneId.of("Asia/Kolkata")
        const val BIG = 5_000_00L
        private fun Entry.day(): LocalDate = Instant.ofEpochMilli(parsed.time).atZone(IST).toLocalDate()
        private fun Entry.paise() = parsed.amountPaise
        private fun median(l: List<Long>) = l.sorted()[l.size / 2]
        private fun near(a: Long, b: Long, pct: Int) = abs(a - b) * 100 <= b * pct

        fun of(all: List<Entry>, today: LocalDate): Patterns {
            val first = YearMonth.from(today).minusMonths(11)
            val span = (0L..11L).map(first::plusMonths)
            val spend = all.filter { it.parsed.direction == Direction.OUT && it.parsed.kind == Kind.NORMAL && it.category != Categories.INVESTMENTS && !YearMonth.from(it.day()).isBefore(first) && !it.day().isAfter(today) }.sortedBy { it.parsed.time }
            val repeats = ArrayList<Repeat>(); val regulars = ArrayList<Regular>(); val left = ArrayList<Entry>()

            for (g in spend.groupBy { it.key?.let { k -> k + "|" + it.parsed.currency } ?: "#${it.id}" }.values) {
                // A deposit to the landlord is not rent: something far above the usual amount stands on its own.
                val mid = median(g.map { it.paise() })
                val (odd, usual) = if (g.size >= 3) g.partition { it.paise() >= BIG && it.paise() * 10 > mid * 18 } else (emptyList<Entry>() to g)
                left += odd
                var open = usual
                val whole = schedule(open, today)
                if (whole != null) { repeats += whole; continue }
                // One shop can bill several subscriptions, each with its own amount.
                for (c in clusters(open)) schedule(c, today)?.takeIf { it.fixed }?.let { repeats += it; open = open - c.toSet() }
                if (open.size >= 6 && open.map { YearMonth.from(it.day()) }.distinct().size >= 3 && open.first().parsed.currency == "INR") {
                    val by = span.map { m -> open.filter { YearMonth.from(it.day()) == m }.sumOf { it.paise() } }
                    val active = maxOf(1, by.dropWhile { it == 0L }.size)
                    regulars += Regular(open, by.sum() / active, median(open.map { it.paise() }), by)
                } else left += open
            }
            val (big, small) = left.partition { it.parsed.currency == "INR" && it.paise() >= BIG }
            val bigIds = big.map { it.id }.toSet()
            val inr = spend.filter { it.parsed.currency == "INR" }
            val months = span.map { m -> val l = inr.filter { YearMonth.from(it.day()) == m }; MonthSplit(m, l.filter { it.id !in bigIds }.sumOf { it.paise() }, l.filter { it.id in bigIds }.sumOf { it.paise() }) }
            // Give a late payment some time before calling it stopped.
            val (live, gone) = repeats.partition { !today.isAfter(it.next.plusDays(if (it.every == Every.WEEK) 5 else if (it.every == Every.MONTH) 12 else 25)) }
            return Patterns(live.sortedBy { it.next }, gone.sortedByDescending { it.last.parsed.time }, regulars.sortedByDescending { it.monthly }, big.sortedByDescending { it.parsed.time }, small, months)
        }

        private fun clusters(g: List<Entry>): List<List<Entry>> {
            val out = ArrayList<MutableList<Entry>>()
            for (e in g) (out.firstOrNull { near(e.paise(), it.last().paise(), 3) } ?: ArrayList<Entry>().also(out::add)) += e
            return out.filter { it.size >= 3 }
        }

        private fun schedule(g: List<Entry>, today: LocalDate): Repeat? {
            if (g.size < 3) return null
            val days = g.map { it.day() }.distinct()
            val gaps = days.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }
            if (gaps.size < 2) return null
            val every = Every.entries.firstOrNull { e ->
                val slack = when (e) { Every.WEEK -> 1; Every.MONTH -> 6; Every.QUARTER -> 12 }
                val fit = gaps.count { abs(it - e.days) <= slack }
                // Weekly habits are common by chance, so they need more proof.
                if (e == Every.WEEK) gaps.size >= 5 && fit * 10 >= gaps.size * 8 else fit >= 2 && fit * 10 >= gaps.size * 7
            } ?: return null
            // A price rise in the last payment is a change, not a new usual amount.
            val before = g.dropLast(1).takeLast(3).map { it.paise() }; val last = g.last().paise(); val mid = median(before)
            val fixed = g.takeLast(6).let { l -> l.count { near(it.paise(), median(l.map { x -> x.paise() }), 12) } * 10 >= l.size * 7 }
            val usual = if (fixed) last else median(g.takeLast(5).map { it.paise() })
            val lastDay = days.last()
            val next = if (every != Every.WEEK) {
                val step = if (every == Every.MONTH) 1L else 3L
                val dom = days.takeLast(5).map { it.dayOfMonth }.sorted().let { it[it.size / 2] }
                YearMonth.from(lastDay).plusMonths(step).let { it.atDay(minOf(dom, it.lengthOfMonth())) }.let { if (ChronoUnit.DAYS.between(lastDay, it) < every.days / 2) it.plusMonths(1) else it }
            } else lastDay.plusDays(every.days.toLong())
            return Repeat(g, every, usual, next, if (fixed && !near(last, mid, 2)) last - mid else 0, fixed)
        }
    }
}
