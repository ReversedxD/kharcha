package app.kharcha.core

import kotlin.test.*

/** Wordings seen on a real phone in 2026. Every name, number and amount here is made up. */
class RealAlertsTest {
    private val parser = Parser()
    private fun txn(s: String, b: String): Parsed = (parser.parse(sms(s, b)) as? ParseResult.Txn)?.parsed ?: fail("not read: ${parser.parse(sms(s, b))} for $b")
    private fun skipped(s: String, b: String) = assertIs<ParseResult.Ignored>(parser.parse(sms(s, b)), b)
    private fun check(s: String, b: String, rupees: Int, name: String?, type: AccountType, kind: Kind = Kind.NORMAL, dir: Direction = Direction.OUT, last4: String? = null, bank: String? = null) {
        val p = txn(s, b)
        assertEquals(rupees * 100L, p.amountPaise, b); assertEquals(name, p.counterparty, b); assertEquals(kind, p.kind, b); assertEquals(dir, p.direction, b)
        assertEquals(type, p.account?.type, b); if (last4 != null) assertEquals(last4, p.account?.last4, b); if (bank != null) assertEquals(bank, p.account?.bank, b)
    }
    private val bank = AccountType.BANK
    private val cc = AccountType.CREDIT_CARD

    @Test fun iciciUpiOnCardHasAName() {
        check("VM-ICICIT-S", "ICICI Bank Credit Card XX7001 debited for INR 85.00 on 12-Dec-26 for UPI-634512345001-GOPAL SNACKS. To dispute call 18001080/SMS BLOCK 7001 to 9215676766", 85, "Gopal Snacks", cc, last4 = "7001")
        check("VM-ICICIT-S", "ICICI Bank Credit Card XX7001 debited for INR 85.00 on 12-Dec-26 for UPI-634512345001-S.K. STORES. To dispute call 18001080/SMS BLOCK 7001 to 9215676766", 85, "S.k. Stores", cc)
        check("VM-ICICIT-S", "ICICI Bank Credit Card XX7001 debited for INR 85.00 on 12-Dec-26 for UPI-634512345001-THE DOSA PLACE. To dispute call 18001080", 85, "The Dosa Place", cc)
        assertEquals("634512345001", txn("VM-ICICIT-S", "Rs 85.00 spent on ICICI Bank Card XX7001 on 12-Dec-26 at UPI-634512345001. Avl Lmt: Rs 90,000.00. To dispute, call 18001080").ref)
    }

    @Test fun billsAndNoticesAreNotSpending() {
        skipped("VM-ICICIT-S", "ICICI Bank Credit Card XX7001 Statement is sent to ab***********yz@gmail.com. Total of Rs 12,500.00 or minimum of Rs 630.00 is due by 30-DEC-26.")
        skipped("VM-ICICIT-S", "Dear Customer, your transaction of Rs 9,000.00 using ICICI Bank Credit Card XX7001 has been converted into EMI on 12-12-26.")
        skipped("VM-HDFCBK-S", "Refund initiated: Amt: Rs.500 on HDFC Bank Credit Card 4321.To receive your Refund,please update your Bank details:https://hdfcbk.io/x Ignore if done.")
        skipped("VM-SLCBNK-S", "Your payment of Rs.500 has failed. Any amount deducted will be credited back in 3-5 days to your bank account. Try again - slice")
        skipped("VM-ICICIT-S", "Dear Customer, The credit limit for your ICICI Bank Credit Card XX7001 has been changed from INR 1,00,000 to INR 2,00,000 on 12-12-26.")
        skipped("VM-PHONPE-S", "You've received an AutoPay request from ACME LTD for Rs.499. Tap to approve. https://phon.pe/x")
        skipped("VM-HDFCBK-S", "Alert:\nINR.649.00 will be debited on 14/12/2026 from HDFC Bank Card 4321 for NETFLIX\nID:abc:https://hdfcbk.io/x")
    }

    @Test fun nonBankSendersAreSkipped() {
        skipped("VM-AIRBLK-S", "Dear customer, Late payment charges for Rs 100 is waived for your Airtel ID 001-123456. Amount received (if any) for this account will be adjusted in your next bill.")
        skipped("VM-AIRBIL-S", "Dear Customer, we have received a payment of Rs. 1299 for your One Airtel Plan ID 1-2345678901. To download the payment receipt, click https://airtel.in/x . This receipt will be available to download for 30 days.")
        skipped("VM-JIOHTT-S", "Yay! Premium 3 Months is successfully activated on your JioHotstar account 9876543210. Amount paid: Rs.499. Expiry date: 1 March, 2027")
        skipped("VM-ICICIL-S", "Update: We are happy to share that we have made the payment for your health policy claim no. HL123 for INR 9000/- via NEFT with transaction ID ICIC123456789012.")
        skipped("VM-GYFTRR-S", "Dear Customer, Claim your voucher worth INR 1000 from HDFC Bank towards milestone spends on your Regalia Credit Card.")
        assertEquals("SBI Card", Senders.sms("VM-MYSBIC-S").bank)
        // A bank we have no list entry for still counts when the message is clearly an account alert.
        check("VM-NEWBNK-S", "Rs 250.00 debited from your a/c XX5566 on 12-12-26 to RAVI KUMAR via UPI", 250, "Ravi Kumar", bank, last4 = "5566")
    }

    @Test fun sliceAlerts() {
        check("VM-SLCEIT-S", "Your slice credit card transaction of Rs. 120 on RAVI TEA is successful. If not you, call 08048329999 - slice", 120, "Ravi Tea", cc, bank = "Slice")
        check("VM-SLCBNK-S", "Your payment of Rs. 120 to Ravi Tea via slice UPI credit card is successful. - slice", 120, "Ravi Tea", cc, bank = "Slice")
        check("VM-SLCBNK-S", "Rs. 120 spent on your credit card XX3344 at The Tea Shop on 12-Dec-26 (UPI Ref: 634512345002). Not you? Call 080-483-29999 - slice", 120, "The Tea Shop", cc, last4 = "3344")
        check("VM-SLCBNK-T", "Repayment of Rs.5000 received for the slice credit card. The amount has been credited to your card account - slice", 5000, null, cc, Kind.CARD_BILL, Direction.IN)
        check("VM-HDFCBK-S", "Sent Rs.5000.00\nFrom HDFC Bank A/C *1234\nTo slice small finance bank\nOn 12/12/26\nRef 634512345003", 5000, "Slice Small Finance Bank", bank)
    }

    @Test fun hdfcMerchantNames() {
        val tail = "On 2026-12-12:14:30:05.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4321 to 7308080808"
        check("VM-HDFCBK-S", "Spent Rs.500 On HDFC Bank Card 4321 At _SHARMA AND SONS.. $tail", 500, "Sharma And Sons", cc)
        check("VM-HDFCBK-S", "Spent Rs.500 On HDFC Bank Card 4321 At THE BOOK SHOP $tail", 500, "The Book Shop", cc)
        check("VM-HDFCBK-S", "Spent Rs.500 On HDFC Bank Card 4321 At S.K. STORES $tail", 500, "S.k. Stores", cc)
        check("VM-HDFCBK-S", "Spent Rs.500 On HDFC Bank Card 4321 At 24SEVEN DELHI $tail", 500, "24seven Delhi", cc)
        check("VM-HDFCBK-S", "Rs.500 spent on HDFC Bank Card XX4321 at US POLO on 2026-12-12:14:30:05.Not you? To Block & Reissue Call 18002586161", 500, "Us Polo", cc)
        check("VM-HDFCBK-S", "Sent Rs.80.00\nFrom HDFC Bank A/C *1234\nTo THE CORNER CAFE\nOn 12/12/26\nRef 634512345004\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808", 80, "The Corner Cafe", bank)
        check("VM-HDFCBK-S", "PAYMENT ALERT!\nINR 1000.00 deducted from HDFC Bank A/C No 1234 towards Groww Invest Tech Private Limited UMRN: HDFC7000000000000001", 1000, "Groww Invest Tech Private Limited", bank)
    }

    @Test fun debitCardIsTheBankAccount() {
        check("VM-HDFCBK-S", "Spent Rs.500 From HDFC Bank Card XX8811 At BIG STORE On 2026-12-12:14:30:05 Bal Rs.9000.10 Not You? Call 18002586161/SMS BLOCK DC 8811 to 7308080808", 500, "Big Store", bank)
        check("VM-HDFCBK-S", "Withdrawn Rs.2000 From HDFC Bank Card XX8811 At +MAIN ROAD On 2026-12-12:14:30:05 Bal Rs.7000.10 Not You? Call 18002586161/SMS BLOCK DC 8811 to 7308080808", 2000, "Main Road", bank, Kind.CASH_WITHDRAWAL)
        check("VM-HDFCBK-S", "UPDATE: INR 700.00 debited from HDFC Bank XX1234 on 12-DEC-26. Info: ACH D- LIC OF INDIA. Avl bal:INR 6,300.10", 700, "Ach D- Lic Of India", bank, last4 = "1234")
    }

    @Test fun moneyInNames() {
        check("VM-HDFCBK-S", "Received!\nINR 9,000.00 in HDFC Bank A/c XX1234\nOn 12-12-26\nFor IMPS -RAVI KUMAR- 634512345005\nAvl bal INR 15,300.10", 9000, "Ravi Kumar", bank, dir = Direction.IN, last4 = "1234")
        check("VM-ICICIT-S", "AMAZON PAY IN E Merchant refund of Rs 300.00 credited to ICICI Bank Credit Card XX7001 on 12-DEC-26. Revised total due Rs 0, minimum due Rs .0", 300, "Amazon Pay In E", cc, Kind.REFUND, Direction.IN)
        check("VM-FEDSCP-S", "You have received a credit of ₹300 for your transaction at ACME on 12-12-2026 14:30:05 using your Scapia Federal credit card - Federal Bank", 300, "Acme", cc, Kind.REFUND, Direction.IN, bank = "Scapia")
        assertEquals("Cashback", txn("VM-AXISBK-S", "Hey! Cashback of INR 200 has been credited to your Axis Bank Flipkart Visa Credit Card XX5511 towards your last month spends - Axis Bank").let { Categorizer.categorize(it, "Cashback") })
        assertEquals(Kind.NORMAL, txn("VM-AXISBK-S", "Hey! Cashback of INR 200 has been credited to your Axis Bank Flipkart Visa Credit Card XX5511 towards your last month spends - Axis Bank").kind)
    }

    @Test fun transferToAnAccountNumber() {
        val p = txn("VM-HDFCBK-S", "HDFC Bank:Rs. 4000.00 debited from a/c *1234 on 12/12/26 to a/c **9988 (UPI Ref No. 634512345006). Not you? Call on 18002586161 to report")
        assertEquals("Account 9988", p.counterparty); assertEquals("1234", p.account?.last4)
        assertTrue(Ledger.toOwnAccount(p, setOf("9988"))); assertFalse(Ledger.toOwnAccount(p, setOf("1234")))
    }

    @Test fun fastagTopUpIsNotSpentTwice() {
        check("VM-IDFCFB-S", "INR 85.00 toll paid from IDFC FIRST Bank FASTag for vehicle no. DL1CAB1234 at Kherki Toll Plaza on 12/12/2026 14:20. Avbl. Bal.: Rs.415.00", 85, "Kherki Toll Plaza", AccountType.WALLET)
        val top = txn("VM-IDFCFB-S", "Dear Customer: IDFC FIRST Bank FASTag on DL1CAB1234 credited with Rs.500.00 on 12/12/2026 14:10. Ref:634512345007 Avbl Bal: Rs.500.00")
        assertEquals(Kind.SELF_TRANSFER, top.kind); assertEquals(Direction.IN, top.direction)
        val paid = txn("VM-HDFCBK-S", "Sent Rs.500.00\nFrom HDFC Bank A/C *1234\nTo IDFC FASTAG\nOn 12/12/26\nRef 634512345099")
        assertEquals(Kind.SELF_TRANSFER, Ledger.findOtherLeg(top, listOf(LedgerEntry(1, paid, setOf(Source.SMS))))?.second)
        assertEquals("Transport", Categorizer.categorize(txn("VM-IDFCFB-S", "INR 85.00 toll paid from IDFC FIRST Bank FASTag for vehicle no. DL1CAB1234 at Kherki on 12/12/2026 14:20. Avbl. Bal.: Rs.415.00"), "toll paid from FASTag"))
    }

    @Test fun twoAlertsForOneCardPayment() {
        val a = txn("VM-HDFCBK-S", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 5000.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4321 ON 12-12-2026.YOUR AVAILABLE LIMIT IS RS. 1000.00")
        val b = txn("VM-HDFCBK-S", "HDFC Bank Online Payment of Rs.5000 vide Ref# ABC123 was credited to your card ending 4321 On 12/DEC/2026_value Date 12/DEC/2026")
        assertEquals(Kind.CARD_BILL, b.kind)
        assertNotNull(Ledger.findDuplicate(b, Source.SMS, listOf(LedgerEntry(1, a, setOf(Source.SMS)))))
    }

    // ---- two alerts for one payment ----
    private fun count(vararg ms: Pair<RawMessage, Long>): Int {
        val l = ArrayList<LedgerEntry>()
        for ((m, _) in ms) {
            val p = (parser.parse(m) as ParseResult.Txn).parsed; val a = Alert(m.source, m.body, m.receivedAt)
            val d = Ledger.findDuplicate(p, m.source, l, a)
            if (d != null) l[l.indexOf(d)] = d.copy(parsed = Ledger.merge(d.parsed, p), alerts = d.alerts + a) else l += LedgerEntry(l.size + 1L, p, setOf(m.source), listOf(a))
        }
        return l.size
    }
    private fun one(s: String, b: String, t: Long) = sms(s, b, t) to t

    @Test fun secondAlertsAreMerged() {
        assertEquals(1, count(
            one("VM-HDFCBK-S", "ALERT:Rs.649.00 spent via HDFC BANK Debit Card XX8811 at NETFLIX on Dec 12 2026 2:30PM without PIN/OTP.Not you?Call 18002586161", at(14, 30)),
            one("VM-HDFCBK-S", "Spent Rs.649 From HDFC Bank Card XX8811 At NETFLIX On 2026-12-12:14:30:05 Bal Rs.9000.10 Not You? Call 18002586161/SMS BLOCK DC 8811 to 7308080808", at(14, 30))))
        assertEquals(1, count(
            one("VM-HDFCBK-S", "PAYMENT ALERT!\nINR 1000.00 deducted from HDFC Bank A/C No 1234 towards Groww Invest Tech Private Limited UMRN: HDFC7000000000000001", at(9, 0)),
            one("VM-HDFCBK-S", "UPDATE: INR 1,000.00 debited from HDFC Bank XX1234 on 12-DEC-26. Info: ACH D- GROWW INVEST TECH-ABC123. Avl bal:INR 6,300.10", at(20, 0))))
        val imps = "Received!\nINR 9,000.00 in HDFC Bank A/c XX1234\nOn 12-12-26\nFor IMPS -RAVI KUMAR- 634512345005\nAvl bal INR 15,300.10"
        assertEquals(1, count(one("VM-HDFCBK-S", imps, at(9, 0)), one("VM-HDFCBK-S", imps, at(9, 1))))
        val back = "Hi! Your txn for ₹300 at ACME on your Scapia Federal Visa credit card has been reversed. Need help? Reach out to Scapia support on the app. -Federal Bank"
        assertEquals(1, count(one("VM-FEDSCP-S", back, at(9, 0)), one("VM-FEDSCP-S", back, at(9, 0))))
    }

    @Test fun separatePaymentsStaySeparate() {
        fun card(t: String, h: Int, m: Int) = one("VM-HDFCBK-S", "Spent Rs.40 On HDFC Bank Card 4321 At METRO On 2026-12-12:$t.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4321 to 7308080808", at(h, m))
        assertEquals(2, count(card("09:00:05", 9, 0), card("09:02:10", 9, 2)))
        fun slice(h: Int, m: Int) = one("VM-SLCBNK-S", "Rs. 120 spent on your credit card XX3344 at Ravi Tea. Not you? Call 080-483-29999 - slice", at(h, m))
        assertEquals(2, count(slice(9, 0), slice(9, 5)))
        fun kotak(ref: String, h: Int) = one("VM-KOTAKB-S", "Sent Rs.20.00 from Kotak Bank AC XX9988 to ravi@okaxis on 12-12-26.UPI Ref $ref. Not you, https://kotak.com/x", at(h, 0))
        assertEquals(2, count(kotak("634512345010", 9), kotak("634512345011", 9)))
        skipped("VM-SLCBNK-S", "Your payment of Rs. 120 to Ravi Tea is pending. The status will be updated within 48 hours. - slice")
    }

    @Test fun tollWithoutTheWordFastag() =
        check("VM-IDFCFB-S", "INR85.00 toll paid from IDFC FIRST Bank Tag for vehicle no. DL1CAB1234 at Kherki Toll Plaza on 12/12/2026 14:20. Avbl. Bal.: INR415.00", 85, "Kherki Toll Plaza", AccountType.WALLET)

    @Test fun autopayAlert() {
        val auto = "AutoPay (E-mandate) Success!\nFor NETFLIX\nTxn Amt:INR649.00\nDt:12/12/2026\nVia:HDFC Bank CC 4321\nMandate ID: abc123\nNot You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4321 to 7308080808"
        check("VM-HDFCBK-S", auto, 649, "Netflix", cc, bank = "HDFC Bank")
        val spent = "Spent Rs.649 On HDFC Bank Card 4321 At NETFLIX On 2026-12-12:14:30:05.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4321 to 7308080808"
        assertEquals(1, count(one("VM-HDFCBK-S", auto, at(14, 31)), one("VM-HDFCBK-S", spent, at(14, 30))))
        check("VM-HDFCBK-S", auto.replace("CC 4321", "DC 8811"), 649, "Netflix", bank)
    }

    @Test fun scapiaVisaAndRupayAreSeparate() {
        val rupay = "Hi! Your txn of ₹90 at RAVI TEA on your Scapia Federal RuPay credit card was successful. Not you? Reach out to Scapia support on the app.- Federal Bank"
        check("VM-FEDSCP-S", rupay, 90, "Ravi Tea", cc, bank = "Scapia RuPay")
        check("VM-FEDSCP-S", rupay.replace("RuPay", "Visa"), 90, "Ravi Tea", cc, bank = "Scapia Visa")
        check("VM-FEDSCP-S", "Hi! We've received your payment of ₹900 towards your Scapia Federal credit card. -Federal Bank", 900, null, cc, Kind.CARD_BILL, Direction.IN, bank = "Scapia")
        assertEquals(2, count(one("VM-FEDSCP-S", rupay, at(9, 0)), one("VM-FEDSCP-S", rupay.replace("RuPay", "Visa"), at(9, 0))))
        assertFalse(Account("SBI", null, cc).compatibleWith(Account("SBI Card", null, cc)))
    }

    @Test fun peopleOnUpiNeedNoLabel() {
        fun cat(name: String, s: String = "Sent Rs.80.00\nFrom HDFC Bank A/C *1234\nTo $name\nOn 12/12/26\nRef 634512345004\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808") = txn("VM-HDFCBK-S", s).let { Categorizer.categorize(it, s) }
        assertEquals(Categories.UPI, cat("SURESH KUMAR"))
        assertEquals("Food & dining", cat("SURESH TEA STALL"))
        assertEquals(Categories.UNLABELLED, cat("SURESH ENTERPRISES PVT LTD"))
        val card = "Spent Rs.500 On HDFC Bank Card 4321 At QWERTY On 2026-12-12:14:30:05.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4321 to 7308080808"
        assertEquals(Categories.UNLABELLED, cat("", card))
    }
}
