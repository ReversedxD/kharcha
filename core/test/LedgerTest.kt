package app.kharcha.core

import kotlin.test.*

class LedgerTest {
    private val parser = Parser()
    private fun p(m: RawMessage) = (parser.parse(m) as ParseResult.Txn).parsed
    private var n = 0L

    /** Runs messages through the same steps the app uses. */
    private fun ingest(vararg ms: RawMessage): List<LedgerEntry> {
        val all = ArrayList<LedgerEntry>()
        for (m in ms) {
            val q = p(m)
            val dup = Ledger.findDuplicate(q, m.source, all)
            if (dup != null) { all[all.indexOf(dup)] = dup.copy(parsed = Ledger.merge(dup.parsed, q), sources = dup.sources + m.source); continue }
            val leg = Ledger.findOtherLeg(q, all)
            if (leg != null) all[all.indexOf(leg.first)] = leg.first.copy(parsed = leg.first.parsed.copy(kind = leg.second))
            all += LedgerEntry(++n, if (leg != null) q.copy(kind = leg.second) else q, setOf(m.source))
        }
        return all
    }

    private val smsSent = sms("VM-HDFCBK-S", "Sent Rs.150.00\nFrom HDFC Bank A/C *1234\nTo ZOMATO LTD\nOn 12/12/26\nRef 634512345678")
    private val mailSent = mail("alerts@hdfcbank.net", "UPI txn", "Rs.150.00 has been debited from account 1234 to VPA zomato@hdfcbank ZOMATO LTD on 12-12-26. Your UPI transaction reference number is 634512345678.", at(16, 0))
    private val appSent = app("com.phonepe.app", "Paid ₹150 to Zomato", "Payment successful", at(14, 34))

    @Test fun threeChannelsOnePayment() {
        for (order in listOf(arrayOf(smsSent, mailSent, appSent), arrayOf(appSent, smsSent, mailSent), arrayOf(mailSent, smsSent, appSent), arrayOf(appSent, mailSent, smsSent))) {
            val l = ingest(*order)
            assertEquals(1, l.size, order.joinToString { it.source.name })
            assertEquals("634512345678", l[0].parsed.ref)
            assertEquals(Account("HDFC Bank", "1234", AccountType.BANK), l[0].parsed.account)
        }
    }

    @Test fun twoTeasStayTwo() {
        fun tea(ref: String, t: Long) = sms("AX-SBIUPI-S", "Dear UPI user A/C X7788 debited by 20.0 on date 12Dec26 trf to RAMESH TEA Refno $ref. -SBI", t)
        assertEquals(2, ingest(tea("634500000001", at(14, 0)), tea("634500000002", at(14, 5))).size)
        fun note(t: Long) = app("com.phonepe.app", "Paid ₹20 to Ramesh Tea", "", t)
        assertEquals(2, ingest(note(at(14, 0)), note(at(14, 5)), tea("634500000001", at(14, 0)), tea("634500000002", at(14, 5))).size)
    }

    @Test fun sameAmountOnDifferentCardsStaysTwo() = assertEquals(2, ingest(
        sms("JD-ICICIT-S", "INR 499.00 spent using ICICI Bank Card XX5006 on 12-Dec-26 on MYNTRA. Avl Limit: INR 1."),
        mail("alerts@hdfcbank.net", "Alert", "Thank you for using your HDFC Bank Credit Card ending 4321 for Rs 499.00 at MYNTRA on 12-12-2026 14:33:10."),
    ).size)

    @Test fun iciciShortNumberMatchesEmail() = assertEquals(1, ingest(
        sms("JD-ICICIT-S", "ICICI Bank Acct XX123 debited for Rs 240.00 on 12-Dec-26; SWIGGY credited. UPI:634512340005."),
        mail("alerts@icicibank.com", "Transaction alert", "Your ICICI Bank Account XX0123 has been debited for INR 240.00 on 12-Dec-26 to SWIGGY. UPI Ref 634512340005."),
    ).size)

    @Test fun transferBetweenOwnAccounts() {
        val l = ingest(
            sms("VM-HDFCBK-S", "Sent Rs.10000.00\nFrom HDFC Bank A/C *1234\nTo SELF\nOn 12/12/26\nRef 634599999999"),
            sms("AX-AXISBK-S", "INR 10000.00 credited\nA/c no. XX9900\n12-12-26, 14:34:10 IST\nUPI/P2A/634599999999/SELF/HDFC\nAxis Bank"),
        )
        assertEquals(listOf(Kind.SELF_TRANSFER, Kind.SELF_TRANSFER), l.map { it.parsed.kind })
    }

    @Test fun cardBillIsNotSpending() {
        val l = ingest(
            sms("VM-HDFCBK-S", "Sent Rs.12500.00\nFrom HDFC Bank A/C *1234\nTo BHARAT CONNECT\nOn 12/12/26\nRef 634588888888"),
            sms("JD-ICICIT-S", "Dear Customer, Payment of Rs 12,500.00 has been received on your ICICI Bank Credit Card XX5006 through Bharat Bill Payment System on 12-DEC-26.", at(18, 0)),
        )
        assertEquals(listOf(Kind.CARD_BILL, Kind.CARD_BILL), l.map { it.parsed.kind })
    }

    @Test fun categories() {
        fun c(name: String?, vpa: String? = null) = Categorizer.byKeyword(name, vpa)
        assertEquals("Food & dining", c("Zomato Ltd")); assertEquals("Groceries", c("Blinkit")); assertEquals("Transport", c("Uber India"))
        assertEquals("Groceries", c("Swiggy Instamart")); assertEquals("Health", c("Shree Medicals")); assertEquals("Food & dining", c("Ramesh Tea Stall"))
        assertNull(c("Vinod Kumar")); assertNull(c("Priya Sharma")); assertNull(c("Barkha Steam Iron Vikas".removePrefix("Barkha Steam Iron ")))
        assertEquals("Transport", c(null, "bmtc.bus@sbi"))
    }

    @Test fun merchantKeys() {
        assertEquals("n:zomato ltd", TextTools.merchantKey("zomato@hdfcbank", "Zomato Ltd"))
        assertEquals("v:9876543210@ybl", TextTools.merchantKey("9876543210@ybl", null))
        assertNull(TextTools.merchantKey("order202612121234567@razorpay", null))
    }
}
