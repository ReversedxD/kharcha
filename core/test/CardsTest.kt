package app.kharcha.core

import java.time.*
import kotlin.test.*

/** Bill wordings as banks sent them in 2026, with made-up numbers. */
class CardsTest {
    private fun bill(s: String, b: String, t: Long = at(9, 0)) = BillReader.read(sms(s, b, t))
    private fun check(s: String, b: String, total: Long, due: LocalDate, last4: String?, bank: String, min: Long? = null) {
        val x = bill(s, b) ?: fail("no bill in: $b")
        assertEquals(total * 100, x.totalPaise, b); assertEquals(due, x.due, b); assertEquals(Account(bank, last4, AccountType.CREDIT_CARD), x.account, b); if (min != null) assertEquals(min * 100, x.minPaise, b)
    }
    private val d30 = LocalDate.of(2026, 12, 30)

    @Test fun everyBank() {
        check("VM-ICICIT-S", "ICICI Bank Credit Card XX7001 Statement is sent to ab***********yz@gmail.com. Total of Rs 12,500.00 or minimum of Rs 630.00 is due by 30-DEC-26.", 12500, d30, "7001", "ICICI Bank", 630)
        check("VM-HDFCBK-S", "HDFC Bank Credit Card XX4321 Statement:\nTotal due: Rs.12500\nMin.due: Rs.630\nPay by 30-12-2026\nDetails: https://hdfcbk.io/x", 12500, d30, "4321", "HDFC Bank", 630)
        check("VM-HDFCBK-S", "Amount Due\nRs.12500 on HDFC Bank Credit Card 4321. Pay it by 30/DEC/2026 via PayZapp > Bill Pay > Credit Card: https://hdfcbk.io/x", 12500, d30, "4321", "HDFC Bank")
        check("VM-AXISBK-S", "Your statement for Axis Bank Credit Card no. XX5511 is generated.\nDue on: 30-12-26\nTotal amt: INR Dr. 12500.00\nMin amt due: INR Dr. 630.00\nPay at https://axbk.io/x", 12500, d30, "5511", "Axis Bank", 630)
        check("VM-AXISBK-S", "Payment of INR 12500.00 for Axis Bank Credit Card no. XX5511 is due on 30-12-26 with minimum amount due of INR 630.00. Ignore if paid.", 12500, d30, "5511", "Axis Bank", 630)
        check("VM-MYSBIC-S", "E-statement of SBI Credit Card ending XX6677 dated 12/12/2026 has been mailed. If not received, SMS ESTMT to 5676791. Total Amt Due Rs 12500; Min Amt Due Rs 630; Payable by 30/12/2026. Click https://sbicard.com/x to pay your bill", 12500, d30, "6677", "SBI Card", 630)
        check("VM-SBICRD-S", "Dear Cardholder, outstanding of Rs. 12500, on your credit card ending 6677 is due on 30-DEC-26. Min. Amount Due: Rs. 630. Kindly ignore if already paid. Click here: https://sbicard.com/x to make online payment.", 12500, d30, "6677", "SBI Card", 630)
        check("VM-SLCBNK-S", "Rs. 12500 is due on your slice credit card by 30th Dec 26. Pay now in the slice app - slice", 12500, d30, null, "Slice")
        check("VM-SLCBNK-S", "Rs. 12500 is due on your slice credit card by 3rd Jan. Pay now in the slice app - slice", 12500, LocalDate.of(2027, 1, 3), null, "Slice")
    }

    @Test fun moneyLeftOnTheCard() = assertEquals(-250_00L, bill("VM-AXISBK-S", "Your statement for Axis Bank Credit Card no. XX5511 is generated.\nDue on: 30-12-26\nTotal amt: INR Cr. 250.00\nMin amt due: INR 0.00")?.totalPaise)

    @Test fun otherMessagesAreNotBills() {
        assertNull(bill("VM-HDFCBK-S", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 5000.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4321 ON 12-12-2026.YOUR AVAILABLE LIMIT IS RS. 1000.00"))
        assertNull(bill("VM-AIRDUE-S", "Dear Customer, Your Airtel Bill of Rs 700 is due for payment on 30-Dec-26 . Pay instantly using Airtel Thanks App"))
        assertNull(bill("+919812345678", "ICICI Bank Credit Card XX7001 Statement. Total of Rs 12,500.00 is due by 30-DEC-26."))
        assertNull(bill("VM-HDFCBK-S", "Spent Rs.500 On HDFC Bank Card 4321 At BIG STORE On 2026-12-12:14:30:05"))
    }

    private var n = 0L
    private fun e(day: Int, rs: Long, name: String, cat: String = "Shopping", dir: Direction = Direction.OUT, kind: Kind = Kind.NORMAL, last4: String = "7001") =
        Entry(++n, Parsed(rs * 100, "INR", dir, kind, Account("ICICI Bank", last4, AccountType.CREDIT_CARD), name, null, null, at(12, 0, day), false), cat, "", setOf(Source.SMS))

    @Test fun cardPageAddsUp() {
        val all = listOf(e(2, 1000, "Shop A"), e(12, 400, "Shop B", "Groceries"), e(14, 600, "Shop A"), e(13, 5000, "x", dir = Direction.IN, kind = Kind.CARD_BILL), e(15, 90, "Bank", "Cashback", Direction.IN), e(3, 80, "Other card", last4 = "1111"), e(4, 70000, "Friend", kind = Kind.FOR_OTHERS))
        val b = Bill(Account("ICICI Bank", "7001", AccountType.CREDIT_CARD), 7000_00, 350_00, d30, at(9, 0, 10))
        val p = CardBook.of(all, listOf(b), LocalDate.of(2026, 12, 24)).single { it.name.endsWith("7001") }
        assertEquals(2000_00, p.thisMonth); assertEquals(p.total, p.categories.sumOf { it.amount }); assertEquals(p.total, p.places.sumOf { it.amount })
        assertEquals("Shop A" to 1600_00L, p.places.first().let { it.name to it.amount }); assertEquals(90_00, p.cashback.amount)
        val s = p.bill!!; assertEquals(5000_00, s.paid.amount); assertEquals(2000_00, s.left); assertFalse(s.settled); assertEquals(1000_00, s.since.amount)
    }

    @Test fun oldBillIsNotShownAsOverdue() {
        val b = Bill(Account("ICICI Bank", "7001", AccountType.CREDIT_CARD), 7000_00, null, LocalDate.of(2026, 6, 11), at(9, 0) - 180L * 86_400_000)
        val p = CardBook.of(listOf(e(12, 400, "Shop")), listOf(b), LocalDate.of(2026, 12, 24)).single()
        assertNull(p.bill); assertEquals(LocalDate.of(2026, 6, 11), p.silentSince)
    }

    @Test fun scapiaBillFromEmail() {
        val b = "Your statement for the cycle\n20 Nov 2026 to 19 Dec 2026 is ready.\nStatement Date: 20 Dec 2026\nPayment Due Date: 08 Jan 2027\nTotal Amount Due\n₹12,500\nMinimum Amount Due\n₹630\nConvert to EMI on the Scapia app"
        val x = BillReader.read(mail("noreply@federalbank.co.in", "Your Scapia Federal credit card statement for December", b))!!
        assertEquals(12500_00L, x.totalPaise); assertEquals(630_00L, x.minPaise); assertEquals(LocalDate.of(2027, 1, 8), x.due); assertEquals("Scapia", x.account.bank)
        assertNull(BillReader.read(mail("x@travel.scapia.cards", "Your Axis Bank card bill is due", "Your Axis Bank card bill is due soon\nDue date: 05 Jan 2027\nTotal amount due\n₹900")))
    }

    @Test fun hdfcBillIsAddedUp() {
        val sent = at(9, 0, 23) // due 10 January, so it holds 17 November to 16 December
        val b = BillReader.read(mail("Emailstatements.cards@hdfcbank.bank.in", "Your HDFC Bank - Millennia Credit Card Statement - December-2026", "Dear Customer, please find the statement attached.", sent))!!
        assertTrue(b.estimated)
        fun h(day: Int, rs: Long, dir: Direction = Direction.OUT, kind: Kind = Kind.NORMAL) = Entry(++n, Parsed(rs * 100, "INR", dir, kind, Account("HDFC Bank", "4321", AccountType.CREDIT_CARD), "S", null, null, at(12, 0, day), false), "Shopping", "", setOf(Source.SMS))
        val p = CardBook.of(listOf(h(3, 1000), h(5, 800, kind = Kind.FOR_OTHERS), h(6, 200, Direction.IN, Kind.REFUND), h(7, 5000, Direction.IN, Kind.CARD_BILL), h(24, 70)), listOf(b), LocalDate.of(2026, 12, 24)).single()
        assertEquals(1600_00, p.bill!!.bill.totalPaise); assertEquals(70_00, p.bill!!.since.amount)
        assertTrue(p.bill!!.bill.estimated); assertFalse(p.bill!!.settled); assertEquals(5000_00L, p.bill!!.lastPaid?.amount)
        // The bank's text after payment replaces the guess with the exact amount.
        val later = CardBook.of(listOf(h(3, 1000), h(24, 1640, Direction.IN, Kind.CARD_BILL)), listOf(b), LocalDate.of(2026, 12, 25)).single().bill!!
        assertEquals(1640_00, later.bill.totalPaise); assertTrue(later.settled); assertFalse(later.bill.estimated); assertNull(later.lastPaid)
    }
}
