package app.kharcha.core

import java.time.*
import java.time.temporal.ChronoUnit

/**
 * When everyday money goes: which days, and what time. Bills, subscriptions, rent and anything of ₹5,000 or more are left out:
 * their timing says nothing about habits, and one of them can tilt a whole day. A day runs from 4 am to 4 am, so a 1 am order on Sunday counts as Saturday night.
 */
class Habits(
    /** By weekday, Monday first, then by [Part]. */
    val cells: List<List<Cell>>,
    /** Average spent on each weekday, Monday first. */
    val days: List<Long>,
    val notes: List<Note>, val from: LocalDate,
) {
    enum class Part(val label: String, val hours: String) { MORNING("Morning", "4 am to noon"), AFTERNOON("Afternoon", "noon to 5 pm"), EVENING("Evening", "5 to 10 pm"), LATE("Late night", "10 pm to 4 am") }

    /** [perWeek] is the average for that part of that day. */
    class Cell(val day: DayOfWeek, val part: Part, val perWeek: Long, val entries: List<Entry>)

    enum class Kind { BIG_DAY, WEEKEND, LATE, SMALL }

    /** One thing that stands out. [money] and [count] are shares in percent; for days, [money] is how far above or below usual. */
    class Note(val kind: Kind, val money: Int, val count: Int, val perMonth: Long, val entries: List<Entry>, val day: DayOfWeek? = null, val mostly: String? = null)

    val average: Long get() = days.sum() / 7
    val biggest: Cell get() = cells.flatten().maxBy { it.perWeek }

    companion object {
        const val SMALL = 200_00L
        private val IST = ZoneId.of("Asia/Kolkata")
        private val timed = setOf(Categories.FEES, "Subscriptions", "Rent & home", Categories.INVESTMENTS)
        private fun Entry.at(): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(parsed.time), IST)
        /** The day a payment belongs to, with nights counted to the day before. */
        fun day(e: Entry): LocalDate = e.at().minusHours(4).toLocalDate()
        fun part(e: Entry): Part = when (e.at().hour) { in 4..11 -> Part.MORNING; in 12..16 -> Part.AFTERNOON; in 17..21 -> Part.EVENING; else -> Part.LATE }
        /** Some emails give only a date, which is stored as midnight or noon. */
        private fun hasTime(e: Entry) = e.at().toLocalTime().let { it != LocalTime.MIDNIGHT && it != LocalTime.NOON }

        /** Null until there is enough to call anything a habit: two months and 60 payments. */
        fun of(p: Patterns, today: LocalDate): Habits? {
            val all = (p.regulars.flatMap { it.entries } + p.rest).filter { it.parsed.currency == "INR" && it.parsed.amountPaise < Patterns.BIG && it.category !in timed && hasTime(it) && !day(it).isAfter(today) }
            if (all.size < 60) return null
            val from = all.minOf(::day)
            if (ChronoUnit.DAYS.between(from, today) < 56) return null
            // How many of each weekday have passed, so a half-finished week doesn't skew the averages.
            val seen = DayOfWeek.entries.map { d -> generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.count { it.dayOfWeek == d } }
            fun sum(l: List<Entry>) = l.sumOf { it.parsed.amountPaise }
            val groups = all.groupBy { day(it).dayOfWeek to part(it) }
            val cells = DayOfWeek.entries.map { d -> Part.entries.map { t -> (groups[d to t] ?: emptyList()).let { Cell(d, t, sum(it) / seen[d.ordinal], it) } } }
            val days = cells.map { it.sumOf { c -> c.perWeek } }
            val total = sum(all); val average = days.sum() / 7; val months = maxOf(1.0, ChronoUnit.DAYS.between(from, today) / 30.4)
            fun share(l: List<Entry>) = (sum(l) * 100.0 / total).toInt2()
            fun part(l: List<Entry>) = (l.size * 100.0 / all.size).toInt2()
            fun month(l: List<Entry>) = (sum(l) / months).toLong()
            fun off(v: Long, usual: Long) = ((v - usual) * 100.0 / usual).toInt2()

            val notes = ArrayList<Note>()
            val top = days.indices.maxBy { days[it] }
            if (off(days[top], average) >= 15) cells[top].flatMap { it.entries }.let { notes += Note(Kind.BIG_DAY, off(days[top], average), part(it), month(it), it, DayOfWeek.entries[top]) }
            val late = all.filter { part(it) == Part.LATE }
            if (part(late) >= 10) notes += Note(Kind.LATE, share(late), part(late), month(late), late, mostly = late.groupBy { it.category }.filterKeys { it !in Categories.automatic }.maxByOrNull { sum(it.value) }?.key)
            val small = all.filter { it.parsed.amountPaise < SMALL }
            if (part(small) >= 25) notes += Note(Kind.SMALL, share(small), part(small), month(small), small)
            // Always answered, even when the answer is "no difference".
            val week = days.take(5).sum() / 5; val end = days.drop(5).sum() / 2
            val sat = cells.drop(5).flatten().flatMap { it.entries }
            if (week > 0) notes += Note(Kind.WEEKEND, off(end, week), part(sat), month(sat), sat)
            return Habits(cells, days, notes, from)
        }

        private fun Double.toInt2() = Math.round(this).toInt()
    }
}

/** The places and people paid most often without a schedule, ranked three ways. */
object Places {
    /** First paid in the last three months, and already three times or more. */
    fun newLately(p: Patterns, today: LocalDate): List<Patterns.Regular> {
        val since = today.minusDays(90)
        val known = p.regulars.map { it.entries }
        return (known + p.rest.filter { it.key != null && it.parsed.currency == "INR" }.groupBy { it.key }.values)
            .filter { l -> l.size >= 3 && Habits.day(l.first()).isAfter(since) && l.first().category != Categories.FEES }
            // A place that began when the records did is not new.
            .filter { l -> (p.regulars.flatMap { it.entries } + p.rest).minOf { it.parsed.time } < l.first().parsed.time - 60L * 86_400_000 }
            .map { l -> val s = l.map { it.parsed.amountPaise }.sorted(); Patterns.Regular(l, l.sumOf { it.parsed.amountPaise } / maxOf(1, ChronoUnit.MONTHS.between(YearMonth.from(Habits.day(l.first())), YearMonth.from(today)) + 1), s[s.size / 2], months(l, today)) }
            .sortedByDescending { it.entries.size }
    }

    private fun months(l: List<Entry>, today: LocalDate) = (11L downTo 0L).map { m -> val x = YearMonth.from(today).minusMonths(m); l.filter { YearMonth.from(Habits.day(it)) == x }.sumOf { it.parsed.amountPaise } }
}
