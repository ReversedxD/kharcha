package app.kharcha.core

import java.time.*
import kotlin.test.*

/** Made-up statements in the usual shapes: label and figure together, a table with figures below, and a credit balance. */
class StatementTest {
    private val sent = at(9, 0, 23)
    private fun read(t: String, last4: String? = null) = StatementReader.read(t, "HDFC Bank", last4, sent)

    @Test fun labelsBesideFigures() {
        val b = read("HDFC Bank Millennia Credit Card Statement\nCard Number 5522XXXXXXXX4321\nStatement Date 21/12/2026\nTotal Amount Due ₹12,500.40\nMinimum Amount Due ₹630.00\nDue Date 10 Jan, 2027\n01/12/2026 BIG STORE 500.00\n02/12/2026 PAYMENT 9,000.00 Cr")!!
        assertEquals(12500_40L, b.totalPaise); assertEquals(630_00L, b.minPaise); assertEquals(LocalDate.of(2027, 1, 10), b.due)
    }

    @Test fun tableWithFiguresBelow() {
        val b = read("Payment Due Date Total Dues Minimum Amount Due\n10/01/2027 12,500.40 630.00\nCredit Limit Available Credit Limit\n2,00,000 1,87,499", "4321")!!
        assertEquals(12500_40L, b.totalPaise); assertEquals(630_00L, b.minPaise); assertEquals(LocalDate.of(2027, 1, 10), b.due)
        val c = read("Minimum Amount Due Total Amount Due Payment Due Date\nRs 630.00 Rs 12,500.40 January 10, 2027")!!
        assertEquals(12500_40L, c.totalPaise); assertEquals(630_00L, c.minPaise); assertEquals(LocalDate.of(2027, 1, 10), c.due)
    }

    @Test fun figureOnTheNextLine() {
        val b = read("TOTAL AMOUNT DUE\n₹12,500.40\nMINIMUM AMOUNT DUE\n₹630.00\nPAYMENT DUE DATE\n10-01-2027")!!
        assertEquals(12500_40L, b.totalPaise); assertEquals(630_00L, b.minPaise); assertEquals(LocalDate.of(2027, 1, 10), b.due)
    }

    @Test fun moneyLeftAndUnreadable() {
        assertEquals(-250_00L, read("Total Payment Due 250.00 Cr\nMinimum Payment Due 0.00 Dr\nPayment Due Date 10/01/2027")?.totalPaise)
        assertNull(read("Dear customer, thank you for banking with us. 10/01/2027")); assertNull(read("Total Amount Due 12,500.40"))
        assertNull(read("Total Amount Due 100.00\nMinimum Amount Due 630.00\nDue Date 10/01/2027"), "a minimum above the total means it was misread")
    }

    @Test fun whichCard() {
        fun c(t: String, mail: String, vararg known: String) = StatementReader.card(t, mail, known.toList())
        assertEquals("5006", c("Card Number : 4315XXXXXXXX5006", "", "5006", "9001"))
        assertEquals("9001", c("6528 XXXX XXXX 9001 and account XX1234", "", "5006", "9001"))
        assertEquals("5006", c("no number here", "Credit Card XX5006 statement", "5006", "9001"))
        assertEquals("6677", c("XXXX XXXX XXXX XX77", "", "6677"), "only two digits shown, but there is one card")
        assertEquals("8888", c("5522XXXXXXXX8888", "", "4321"), "a replaced card keeps its own number")
        assertNull(c("no number here", "", "5006", "9001"), "two cards and no number")
        assertNull(c("XX5006 and XX9001", "", "5006", "9001"))
    }

    @Test fun sliceLayout() {
        val t = "Someone's\nCredit card statement\nX X X X  X X X X  X X X X  3 3 4 4\n30 NOV - 29 DEC\n₹12,500.40 due\nDue on 5 Jan\nStatement summary\nSpends ₹12,300.00\nFees & charges ₹200.40\nInterest ₹0.00\nTotal amount due ₹12,500.40\nMin amount due ₹1,250.00\nB Big Store ₹340\n28 Dec '26 • UPI"
        val b = StatementReader.read(t, "Slice", "3344", at(9, 0, 30))!!
        assertEquals(12500_40L, b.totalPaise); assertEquals(1250_00L, b.minPaise); assertEquals(LocalDate.of(2027, 1, 5), b.due)
        assertEquals("3344", StatementReader.card(t, "", listOf("3344", "9001")))
    }

    @Test fun hintIsTheRuleNotTheWarning() {
        val axis = "Dear Customer,\nDo not share your user ID, password, Credit Card number with anyone.\nPassword\nEnter the first four letters of your name in UPPER CASE and your date of birth in DDMM format.\nFor example:\nName\nRAHUL"
        val h = StatementReader.passwordHint(axis)!!
        assertTrue("first four letters" in h && "Do not share" !in h, h)
        assertNull(StatementReader.passwordHint("Do not share your user ID, password or OTP with anyone.\nYour statement is attached."))
        assertTrue("Scapia app" in StatementReader.passwordHint("Your statement is ready\nView your statement password on the Scapia app: Card > Statements")!!)
    }

    @Test fun axisPutsItsOwnDateAfterTheDueDate() {
        val b = read("PAYMENT SUMMARY\nTotal Payment Due Minimum Payment Due Statement Period Payment Due Date Statement Generation Date\n12,500.40   Dr 630.00   Dr 21/11/2026 - 20/12/2026 10/01/2027 21/12/2026\nCredit Card Number Credit Limit", "5511")!!
        assertEquals(12500_40L, b.totalPaise); assertEquals(630_00L, b.minPaise); assertEquals(LocalDate.of(2027, 1, 10), b.due)
    }

    @Test fun hdfcPrintsASum() {
        val b = read("Billing Period 21 Nov, 2026 - 20 Dec, 2026\nPAYMENTS/CREDITS PURCHASES/DEBIT\nPREVIOUS STATEMENT DUES FINANCE CHARGES TOTAL AMOUNT DUE\nRECEIVED (Current Billing Cycle)\n_\nC10,000.00 C10,000.00 + C12,400.40 + C100.00 = C12,500.40\nTOTAL CREDIT LIMIT\nAVAILABLE CREDIT LIMIT AVAILABLE CASH LIMIT\n(Including Cash) MINIMUM DUE DUE DATE\nC630.00 10 Jan, 2027\nC2,00,000 C1,87,499 C80,000", "4321")!!
        assertEquals(12500_40L, b.totalPaise); assertEquals(630_00L, b.minPaise); assertEquals(LocalDate.of(2027, 1, 10), b.due)
    }

    @Test fun hintKeepsBothWays() {
        val h = StatementReader.passwordHint("Your statement is attached.\nOption 1: Enter the first four letters of your name in UPPER CASE and your date of birth in DDMM format.\nFor example:\nName\nC.K. RAVI\nDate of Birth\n05 Aug\nPassword\nCKRA0508\nOption 2: Enter the first four letters of your name in UPPER CASE and the last four digits of your credit card number.\nName\nC.K. RAVI\nPassword\nCKRA4321\nWarm regards,\nAxis Bank\nManage your card in our app")!!
        assertTrue(h.startsWith("Option 1") && "Option 2" in h && "CKRA4321" in h && "Warm regards" !in h, h)
    }

    @Test fun hintFromEmail() {
        val h = StatementReader.passwordHint("Dear Customer,\nYour statement is attached. Never share your password with anyone.\nPassword to view your Credit Card e-statement: First 4 letters of your name followed by DDMM of your Date of Birth\nFor example:\nName: RAVI KUMAR Date of Birth: 05 Aug\nPassword: ravi0508\nVisit us at our branch.")!!
        assertTrue("First 4 letters of your name followed by DDMM" in h, h); assertNull(StatementReader.passwordHint("Your statement is ready."))
    }
}
