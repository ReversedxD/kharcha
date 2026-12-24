package app.kharcha.core

import kotlin.test.*

class ActualTest {
    private var n = 0L
    private fun e(rs: Long, d: Direction, k: Kind = Kind.NORMAL, cat: String = "Other", type: AccountType = AccountType.BANK, name: String? = "X", bank: String = "HDFC Bank", h: Int = 1) =
        Entry(++n, Parsed(rs * 100, "INR", d, k, Account(if (type == AccountType.CASH) null else bank, null, type), name, null, null, at(h, 0), false), cat, "", setOf(Source.SMS))
    private val o = Direction.OUT; private val i = Direction.IN

    @Test fun everyStepAddsUp() {
        val a = Actual.of(listOf(
            e(5000, o), e(300, o, type = AccountType.CASH), e(2000, o, Kind.CASH_WITHDRAWAL, Categories.CASH), e(9000, o, Kind.CARD_BILL), e(4000, o, Kind.SELF_TRANSFER), e(80000, o, Kind.FOR_OTHERS), e(1000, o, cat = Categories.INVESTMENTS),
            e(50000, i, cat = "Salary"), e(20000, i, cat = "From family"), e(9000, i, Kind.CARD_BILL), e(4000, i, Kind.SELF_TRANSFER), e(84000, i, Kind.FOR_OTHERS), e(700, i, Kind.REFUND), e(14000, i, Kind.RETURNED),
        ))
        assertEquals(6300_00, a.out.actual); assertEquals(70000_00, a.into.actual); assertEquals(63700_00, a.kept)
        for (s in listOf(a.out, a.into)) assertEquals(s.actual, s.raw - s.less.sumOf { it.amount })
        assertEquals(a.out.actual, a.out.made.sumOf { it.amount }); assertEquals(a.into.actual, a.into.made.sumOf { it.amount })
        assertEquals(listOf("Salary", "From family"), a.into.made.map { it.name })
    }

    @Test fun moneyThatCameBackIsAsked() {
        val all = listOf(e(900, o, name = "Neha", h = 1), e(900, i, name = "Neha", cat = "From people", h = 5), e(5000, o, name = "Hotel", h = 2), e(5000, i, name = "Arjun", cat = "From people", h = 6), e(50, o, name = "Tea", h = 3), e(50, i, name = "Ravi", cat = "From people", h = 4))
        val d = Doubts.of(all, emptySet()).filterIsInstance<Doubt.Back>()
        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L)), d.map { x -> x.entries.map { it.id } }.sortedBy { it.first() })
    }
}
