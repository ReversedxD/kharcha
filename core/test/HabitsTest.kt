package app.kharcha.core

import java.time.*
import kotlin.test.*

class HabitsTest {
    private var n = 0L
    private val today = LocalDate.of(2026, 12, 24)
    private fun e(at: LocalDateTime, rs: Long, name: String = "Shop ${n % 40}", cat: String = "Food & dining") =
        Entry(++n, Parsed(rs * 100, "INR", Direction.OUT, Kind.NORMAL, null, name, null, null, at.atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli(), false), cat, "", setOf(Source.SMS))
    private val days = (0L..181L).map { today.minusDays(it) }
    /** ₹300 at 1:15 pm every day, and more on Saturdays. */
    private fun plain() = days.map { e(it.atTime(13, 15), if (it.dayOfWeek == DayOfWeek.SATURDAY) 900 else 300) }
    private fun run(l: List<Entry>) = Habits.of(Patterns.of(l, today), today)

    @Test fun biggestDay() {
        val h = run(plain())!!
        assertEquals(900_00, h.days[5]); assertEquals(300_00, h.days[0])
        val b = h.notes.first { it.kind == Habits.Kind.BIG_DAY }
        assertEquals(DayOfWeek.SATURDAY, b.day); assertEquals(133, b.money)
        assertEquals(DayOfWeek.SATURDAY to Habits.Part.AFTERNOON, h.biggest.let { it.day to it.part })
        assertEquals(100, h.notes.first { it.kind == Habits.Kind.WEEKEND }.money)
        assertTrue(h.notes.none { it.kind == Habits.Kind.LATE || it.kind == Habits.Kind.SMALL })
    }

    @Test fun afterMidnightBelongsToTheNightBefore() {
        val sunday = e(LocalDateTime.of(2026, 12, 20, 1, 30), 500)
        assertEquals(LocalDate.of(2026, 12, 19), Habits.day(sunday)); assertEquals(Habits.Part.LATE, Habits.part(sunday))
        assertEquals(Habits.Part.MORNING, Habits.part(e(LocalDateTime.of(2026, 12, 20, 4, 0), 1)))
        assertEquals(Habits.Part.LATE, Habits.part(e(LocalDateTime.of(2026, 12, 20, 22, 0), 1)))
    }

    @Test fun lateNightsAndSmallPayments() {
        val h = run(plain() + days.filter { it.dayOfMonth % 3 == 0 }.map { e(it.atTime(23, 40), 400) } + days.map { e(it.atTime(17, 30), 20, "Tea ${it.dayOfMonth % 9}") })!!
        val late = h.notes.first { it.kind == Habits.Kind.LATE }
        assertEquals("Food & dining", late.mostly); assertTrue(late.entries.all { Habits.part(it) == Habits.Part.LATE }); assertTrue(late.count in 12..18, "${late.count}")
        val small = h.notes.first { it.kind == Habits.Kind.SMALL }
        assertEquals(182, small.entries.size); assertTrue(small.money < small.count)
    }

    @Test fun evenWeekStillGetsAWeekendAnswer() {
        val h = run(days.map { e(it.atTime(13, 15), 300) })!!
        assertEquals(listOf(Habits.Kind.WEEKEND), h.notes.map { it.kind }); assertEquals(0, h.notes.single().money)
    }

    @Test fun billsAndDatesWithoutATimeAreLeftOut() {
        val h = run(plain() + days.map { e(it.atTime(2, 0), 5, "App ${it.dayOfMonth}", "Subscriptions") } + days.map { e(it.atStartOfDay(), 700, "Mail ${it.dayOfMonth}") })!!
        assertEquals(182, h.cells.flatten().sumOf { it.entries.size })
    }

    @Test fun largeRegularPaymentsAreNotEveryday() {
        val h = run(plain() + (0L..7L).map { e(today.minusDays(it * 17 + 2).atTime(20, 10), 9000 + it * 700, "Friend", "UPI transaction") })!!
        assertEquals(182, h.cells.flatten().sumOf { it.entries.size })
    }

    @Test fun tooLittleToSay() { assertNull(run(plain().take(40))); assertNull(run(emptyList())); assertNull(run((0L..9L).flatMap { d -> (0..9).map { e(today.minusDays(d).atTime(10 + it, 5), 100) } })) }

    @Test fun newPlace() {
        val p = Patterns.of(plain() + listOf(3L, 17, 21, 40).map { e(today.minusDays(it).atTime(19, 5), 250, "New Cafe") } + listOf(100L, 60, 9).map { e(today.minusDays(it).atTime(19, 5), 250, "Old Cafe") }, today)
        val l = Places.newLately(p, today)
        assertEquals("New Cafe", l.single().entries.first().parsed.counterparty); assertEquals(4, l.single().entries.size)
    }
}
