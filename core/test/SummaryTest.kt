package app.kharcha.core

import kotlin.test.*

class SummaryTest {
    private var id = 0L
    private fun e(rupees: Long, cat: String, dir: Direction = Direction.OUT, kind: Kind = Kind.NORMAL, type: AccountType = AccountType.BANK, cur: String = "INR", day: Int = 1) =
        Entry(++id, Parsed(rupees * 100, cur, dir, kind, Account(if (type == AccountType.CASH) null else "HDFC Bank", null, type), "X", null, null, day.toLong(), false), cat, "", setOf(Source.SMS))

    private fun sum(vararg es: Entry) = Summary.of(es.toList()) { it.toInt() }

    @Test fun totals() {
        val s = sum(
            e(500, "Shopping", day = 1), e(200, "Food & dining", day = 2), e(100, "Shopping", Direction.IN, Kind.REFUND, day = 3),
            e(50_000, "Salary", Direction.IN), e(9_000, "Other", kind = Kind.CARD_BILL), e(9_000, "Other", Direction.IN, Kind.CARD_BILL),
            e(3_000, "Other", kind = Kind.SELF_TRANSFER), e(1_000, Categories.INVESTMENTS), e(20, "Subscriptions", cur = "USD"),
        )
        assertEquals(600_00, s.spent); assertEquals(50_000_00, s.income); assertEquals(9_000_00, s.cardBills)
        assertEquals(3_000_00, s.transfers); assertEquals(1_000_00, s.invested); assertEquals(1, s.foreign.size)
        assertEquals(listOf("Shopping" to 400_00L, "Food & dining" to 200_00L), s.byCategory)
        assertEquals(s.spent, s.byCategory.sumOf { it.second }); assertEquals(s.spent + s.refunds, s.byDay.values.sum())
    }

    @Test fun cashIsNotCountedTwice() {
        val atm = { r: Long -> e(r, Categories.CASH, kind = Kind.CASH_WITHDRAWAL) }
        assertEquals(2000_00, sum(atm(2000), e(200, "Transport", type = AccountType.CASH)).spent)
        assertEquals(700_00, sum(atm(500), e(700, "Transport", type = AccountType.CASH)).spent)
    }

    @Test fun moneyFormat() {
        assertEquals("₹1,23,456.78", money(12_345_678)); assertEquals("₹999", money(99_900)); assertEquals("₹1,000", money(100_000))
        assertEquals("₹12,34,567", money(123_456_700)); assertEquals("-₹50", money(-5_000)); assertEquals("USD 20", money(2_000, "USD"))
        assertEquals("₹1,235", money(123_456, decimals = false))
    }
}

class PassThroughTest {
    private fun e(rs: Long, d: Direction, k: Kind, last4: String = "4321") = Entry(rs, Parsed(rs * 100, "INR", d, k, Account("HDFC Bank", last4, AccountType.CREDIT_CARD), "X", null, null, 1, false), "Other", "", setOf(Source.SMS))

    @Test fun moneyForOthersIsNotSpendingOrIncome() {
        val s = Summary.of(listOf(e(500, Direction.OUT, Kind.NORMAL), e(90_000, Direction.OUT, Kind.FOR_OTHERS), e(91_000, Direction.IN, Kind.FOR_OTHERS), e(14_000, Direction.IN, Kind.RETURNED))) { 1 }
        assertEquals(500_00, s.spent); assertEquals(0, s.income); assertEquals(90_000_00, s.forOthers); assertEquals(91_000_00, s.paidBack)
    }

    @Test fun replacedCardCountsAsOne() {
        Cards.names = mapOf("HDFC Bank|CREDIT_CARD|4321" to "Millennia", "HDFC Bank|CREDIT_CARD|1111" to "Millennia")
        try { assertEquals(listOf("Millennia" to 700_00L), Summary.of(listOf(e(500, Direction.OUT, Kind.NORMAL), e(200, Direction.OUT, Kind.NORMAL, "1111"))) { 1 }.byAccount) } finally { Cards.names = emptyMap() }
    }
}
