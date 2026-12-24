package app.kharcha.core

import java.time.*
import kotlin.test.*

class PatternsTest {
    private var n = 0L
    private val today = LocalDate.of(2026, 12, 24)
    private fun e(day: LocalDate, rs: Long, name: String?, cur: String = "INR", kind: Kind = Kind.NORMAL, cat: String = "Other") =
        Entry(++n, Parsed(rs * 100, cur, Direction.OUT, kind, null, name, null, null, day.atTime(12, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli(), false), cat, "", setOf(Source.SMS))
    private fun monthly(rs: Long, name: String, day: Int, from: Int = 1, to: Int = 12, cur: String = "INR") = (from..to).map { LocalDate.of(2026, it, day) }.filter { !it.isAfter(today) }.map { e(it, rs, name, cur) }
    private fun run(vararg l: List<Entry>) = Patterns.of(l.toList().flatten(), today)

    @Test fun subscriptionAndNextDate() {
        val p = run(monthly(649, "Netflix", 5))
        val r = p.repeating.single()
        assertEquals(Patterns.Every.MONTH, r.every); assertEquals(649_00, r.usual); assertEquals(LocalDate.of(2027, 1, 5), r.next); assertEquals(0, r.changedBy)
        assertEquals(649_00, p.monthlyCost)
    }

    @Test fun priceRise() = assertEquals(150_00, run(monthly(649, "Netflix", 5, to = 11), listOf(e(LocalDate.of(2026, 12, 5), 799, "Netflix"))).repeating.single().let { assertEquals(799_00, it.usual); it.changedBy })

    @Test fun depositIsNotRent() {
        val p = run(monthly(18000, "Landlord", 1), listOf(e(LocalDate.of(2026, 6, 12), 60000, "Landlord")))
        assertEquals(18000_00, p.repeating.single().usual); assertEquals(60000_00, p.oneOffs.single().parsed.amountPaise)
    }

    @Test fun cancelledSubscriptionStops() { val p = run(monthly(999, "Gym", 10, to = 7)); assertTrue(p.repeating.isEmpty()); assertEquals("Gym", p.stopped.single().last.parsed.counterparty) }

    @Test fun payDayMovesAndExtraPaymentInOneMonth() {
        val days = listOf(4, 2, 3, 1, 3, 3, 4, 4, 3, 3).mapIndexed { i, d -> LocalDate.of(2026, i + 2, d) } + listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 10))
        val p = run(days.map { e(it, 300, "Maid (laundry)") })
        assertEquals(12, p.repeating.single().entries.size)
    }

    @Test fun twoSubscriptionsFromOneShop() {
        val other = listOf(20 to 1, 33 to 4, 77 to 9).map { (rs, m) -> e(LocalDate.of(2026, m, 17), rs.toLong(), "Google") }
        val p = run(monthly(130, "Google", 3), monthly(1950, "Google", 21), other)
        assertEquals(setOf(130_00L, 1950_00L), p.repeating.map { it.usual }.toSet())
    }

    @Test fun habitsAreRegularsNotSchedules() {
        val p = run((0..60).map { e(today.minusDays(it * 5L + it % 3), 150L + it * 7 % 90, "Tea") })
        assertTrue(p.repeating.isEmpty()); assertEquals("Tea", p.regulars.single().entries.first().parsed.counterparty)
    }

    @Test fun everyPaymentIsInExactlyOneGroup() {
        val all = monthly(649, "Netflix", 5) + monthly(18000, "Landlord", 1) + monthly(20, "Openai", 15, cur = "USD") + (0..40).map { e(today.minusDays(it * 7L + it % 4), 90, "Tea") } + (1..9).map { e(LocalDate.of(2026, it, 9), it * 2100L, "Shop $it") } + e(today, 90000, "Friend", kind = Kind.FOR_OTHERS) + e(today, 100, null)
        val p = Patterns.of(all, today)
        val ids = (p.repeating + p.stopped).flatMap { it.entries } + p.regulars.flatMap { it.entries } + p.oneOffs + p.rest
        assertEquals(all.filter { it.counted }.map { it.id }.sorted(), ids.map { it.id }.sorted())
        assertEquals(all.filter { it.counted && it.parsed.currency == "INR" }.sumOf { it.parsed.amountPaise }, p.months.sumOf { it.ordinary + it.oneOff })
        assertTrue(p.repeating.any { !it.inRupees }); assertEquals(12, p.months.size)
        assertTrue(p.oneOffs.none { it.parsed.kind == Kind.FOR_OTHERS })
    }

    @Test fun quarterlyKeepsItsDay() {
        val r = run(listOf(1, 4, 7, 10).map { e(LocalDate.of(2026, it, 15), 4200, "Star Health") }).repeating.single()
        assertEquals(Patterns.Every.QUARTER, r.every); assertEquals(LocalDate.of(2027, 1, 15), r.next)
    }
}
