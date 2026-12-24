package app.kharcha.core

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.*

private val IST = ZoneId.of("Asia/Kolkata")
internal fun at(h: Int, m: Int, day: Int = 12): Long = LocalDateTime.of(2026, 12, day, h, m).atZone(IST).toInstant().toEpochMilli()
internal fun sms(sender: String, body: String, t: Long = at(14, 35)) = RawMessage(Source.SMS, sender, "", body, t)
internal fun mail(from: String, subject: String, body: String, t: Long = at(14, 35)) = RawMessage(Source.EMAIL, from, subject, body, t)
internal fun app(pkg: String, title: String, body: String, t: Long = at(14, 35)) = RawMessage(Source.APP, pkg, title, body, t)

class ParserTest {
    private val parser = Parser()

    private fun txn(m: RawMessage): Parsed = when (val r = parser.parse(m)) {
        is ParseResult.Txn -> r.parsed
        else -> fail("expected a transaction, got $r for: ${m.title} ${m.body}")
    }

    private fun check(
        m: RawMessage, rupees: Double, dir: Direction, bank: String?, last4: String?, type: AccountType,
        name: String?, ref: String? = null, kind: Kind = Kind.NORMAL, vpa: String? = null,
    ) {
        val p = txn(m)
        assertEquals(Math.round(rupees * 100), p.amountPaise, "amount: ${m.body}")
        assertEquals(dir, p.direction, "direction: ${m.body}")
        assertEquals(Account(bank, last4, type), p.account, "account: ${m.body}")
        assertEquals(name, p.counterparty, "name: ${m.body}")
        assertEquals(ref, p.ref, "ref: ${m.body}")
        assertEquals(kind, p.kind, "kind: ${m.body}")
        if (vpa != null) assertEquals(vpa, p.vpa, "vpa: ${m.body}")
    }

    private fun ignored(m: RawMessage) = assertIs<ParseResult.Ignored>(parser.parse(m), "should be ignored: ${m.body}")

    private val out = Direction.OUT
    private val inn = Direction.IN
    private val acc = AccountType.BANK
    private val cc = AccountType.CREDIT_CARD

    // ---- HDFC ----
    @Test fun hdfcUpiSent() = check(
        sms("VM-HDFCBK-S", "Sent Rs.150.00\nFrom HDFC Bank A/C *1234\nTo ZOMATO LTD\nOn 12/12/26\nRef 634512345678\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808"),
        150.0, out, "HDFC Bank", "1234", acc, "Zomato Ltd", "634512345678")

    @Test fun hdfcCardSpend() {
        val m = sms("AD-HDFCBK-S", "Spent Rs.1250.50 On HDFC Bank Card 4321 At AMAZON PAY INDIA On 2026-12-12:14:33:10.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 4321 to 7308080808")
        check(m, 1250.5, out, "HDFC Bank", "4321", cc, "Amazon Pay India")
        assertEquals(at(14, 33), txn(m).time)
    }

    @Test fun hdfcRupayCardOnUpi() = check(
        sms("VM-HDFCBK-S", "Txn Rs.350.00\nOn HDFC Bank Card 8899\nAt q123456789@ybl \nby UPI 634512340001\nOn 12-12\nNot You?\nCall 18002586161/SMS BLOCK CC 8899 to 7308080808"),
        350.0, out, "HDFC Bank", "8899", cc, null, "634512340001", vpa = "q123456789@ybl")

    @Test fun hdfcCredit() = check(
        sms("VM-HDFCBK-S", "Credit Alert!\nRs.5000.00 credited to HDFC Bank A/c XX1234 on 12-12-26 from VPA john.doe@okaxis (UPI 634512340002)"),
        5000.0, inn, "HDFC Bank", "1234", acc, "John Doe", "634512340002", vpa = "john.doe@okaxis")

    @Test fun hdfcSalary() {
        val p = txn(sms("VM-HDFCBK-S", "Update! INR 85,000.00 deposited in HDFC Bank A/c XX1234 on 30-NOV-26 for NEFT Cr-CITI0000004-ACME TECHNOLOGIES PVT LTD-SALARY NOV-CITIN26123456789.Avl bal INR 1,20,345.67. Cheque deposits in A/C are subject to clearing"))
        assertEquals(8_500_000, p.amountPaise); assertEquals(inn, p.direction); assertEquals("Acme Technologies Pvt Ltd", p.counterparty)
    }

    @Test fun hdfcCardBillReceived() = check(
        sms("VM-HDFCBK-S", "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 12500.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 4321 ON 12-12-2026.YOUR AVAILABLE LIMIT IS RS. 195000.00"),
        12500.0, inn, "HDFC Bank", "4321", cc, null, kind = Kind.CARD_BILL)

    @Test fun hdfcUpiEmail() = check(
        mail("HDFC Bank InstaAlerts <alerts@hdfcbank.net>", "❗ You have done a UPI txn. Check details!",
            "Dear Customer,\nRs.45.00 has been debited from account 1234 to VPA paytmqr5abcde@ptys RAMESH TEA STALL on 12-12-26. Your UPI transaction reference number is 634512340003. If you did not authorize this transaction, please report it immediately by calling 18002586161 Or SMS BLOCK UPI to 7308080808. Warm Regards, HDFC Bank. Never share your OTP, PIN with anyone. Avail a loan up to Rs 5,00,000 now."),
        45.0, out, "HDFC Bank", "1234", acc, "Ramesh Tea Stall", "634512340003", vpa = "paytmqr5abcde@ptys")

    @Test fun hdfcRupayEmail() = check(
        mail("alerts@hdfcbank.bank.in", "UPI txn on your RuPay card",
            "Dear Customer, Rs.80.00 has been debited from your HDFC Bank RuPay Credit Card XX8899 to bharatpe.90012345@fbpe METRO JUICE CENTRE on 12-12-26. Your UPI transaction reference number is 634512340004."),
        80.0, out, "HDFC Bank", "8899", cc, "Metro Juice Centre", "634512340004")

    @Test fun hdfcCardEmail() = check(
        mail("alerts@hdfcbank.net", "Alert : Update on your HDFC Bank Credit Card",
            "Dear Card Member, Thank you for using your HDFC Bank Credit Card ending 4321 for Rs 1250.50 at AMAZON PAY INDIA on 12-12-2026 14:33:10. Authorization code:- 012345. After the above transaction, the available balance on your card is Rs 95000.00 and the total outstanding is Rs 5000.00."),
        1250.5, out, "HDFC Bank", "4321", cc, "Amazon Pay India")

    // ---- ICICI ----
    @Test fun iciciUpi() = check(
        sms("JD-ICICIT-S", "ICICI Bank Acct XX123 debited for Rs 240.00 on 12-Dec-26; SWIGGY credited. UPI:634512340005. Call 18002662 for dispute. SMS BLOCK 123 to 9215676766."),
        240.0, out, "ICICI Bank", "123", acc, "Swiggy", "634512340005")

    @Test fun iciciCard() = check(
        sms("JD-ICICIT-S", "INR 1,299.00 spent using ICICI Bank Card XX5006 on 12-Dec-26 on MYNTRA. Avl Limit: INR 1,00,000.00. If not you, call 1800 2662/SMS BLOCK 5006 to 9215676766."),
        1299.0, out, "ICICI Bank", "5006", cc, "Myntra")

    @Test fun iciciCredit() = check(
        sms("JD-ICICIT-S", "Dear Customer, Acct XX123 is credited with Rs 500.00 on 12-Dec-26 from PRIYA SHARMA. UPI:634512340006-ICICI Bank."),
        500.0, inn, "ICICI Bank", "123", acc, "Priya Sharma", "634512340006")

    @Test fun iciciCardPayment() = check(
        sms("JD-ICICIT-S", "Dear Customer, Payment of Rs 5,000.00 has been received on your ICICI Bank Credit Card XX5006 through Bharat Bill Payment System on 12-DEC-26."),
        5000.0, inn, "ICICI Bank", "5006", cc, null, kind = Kind.CARD_BILL)

    @Test fun iciciCardEmail() = check(
        mail("ICICI Bank Credit Cards <credit_cards@icicibank.com>", "Transaction alert for your ICICI Bank Credit Card",
            "Dear Customer, Your ICICI Bank Credit Card XX5006 has been used for a transaction of INR 1,299.00 on Dec 12, 2026 at 02:33:10. Info: MYNTRA DESIGNS. The Available Credit Limit on your card is INR 1,00,000.00 and Total Credit Limit is INR 2,00,000.00."),
        1299.0, out, "ICICI Bank", "5006", cc, "Myntra Designs")

    @Test fun iciciDollarSpend() {
        val p = txn(sms("JD-ICICIT-S", "USD 20.00 spent using ICICI Bank Card XX5006 on 12-Dec-26 on OPENAI. Avl Limit: INR 1,00,000.00."))
        assertEquals(2000, p.amountPaise); assertEquals("USD", p.currency); assertEquals("Openai", p.counterparty)
    }

    // ---- SBI ----
    @Test fun sbiUpiWithoutCurrencySymbol() = check(
        sms("AX-SBIUPI-S", "Dear UPI user A/C X7788 debited by 45.0 on date 12Dec26 trf to RAMESH KIRANA Refno 634512340007. If not u? call 1800111109. -SBI"),
        45.0, out, "SBI", "7788", acc, "Ramesh Kirana", "634512340007")

    @Test fun sbiCredit() {
        val p = txn(sms("AX-SBIUPI-S", "Dear SBI User, your A/c X7788-credited by Rs.500 on 12Dec26 transfer from PRIYA SHARMA Ref No 634512340008 -SBI"))
        assertEquals(50_000, p.amountPaise); assertEquals(inn, p.direction); assertEquals("634512340008", p.ref); assertEquals("Priya Sharma", p.counterparty)
    }

    @Test fun sbiCard() = check(
        sms("VM-SBICRD-S", "Rs.1,250.00 spent on your SBI Credit Card ending 6677 at BIGBASKET on 12/12/26. Trxn. not done by you? Report at https://sbicard.com/Dispute"),
        1250.0, out, "SBI Card", "6677", cc, "Bigbasket")

    @Test fun sbiCardUpi() = check(
        sms("VM-SBICRD-S", "Rs.75.00 spent on your SBI Credit Card ending with 6677 at SHREE MEDICALS on 12-12-26 via UPI (Ref No. 634512340009). Trxn. Not done by you? Report at https://sbicard.com/Dispute"),
        75.0, out, "SBI Card", "6677", cc, "Shree Medicals", "634512340009")

    // ---- Axis ----
    @Test fun axisUpi() {
        val m = sms("AX-AXISBK-S", "INR 240.00 debited\nA/c no. XX9900\n12-12-26, 14:33:10\nUPI/P2M/634512340010/BLINKIT\nNot you? SMS BLOCKUPI Cust ID to 919951860002\nAxis Bank")
        check(m, 240.0, out, "Axis Bank", "9900", acc, "Blinkit", "634512340010")
        assertEquals(at(14, 33), txn(m).time)
    }

    @Test fun axisCard() = check(
        sms("AX-AXISBK-S", "Spent INR 1250\nAxis Bank Card no. XX3344\n12-12-26 14:33:10 IST\nUBER INDIA\nAvl Limit: INR 100000\nNot you? SMS BLOCK 3344 to 919951860002"),
        1250.0, out, "Axis Bank", "3344", cc, "Uber India")

    @Test fun axisCredit() = check(
        sms("AX-AXISBK-S", "INR 500.00 credited\nA/c no. XX9900\n12-12-26, 14:33:10 IST\nUPI/P2A/634512340011/PRIYA SHARMA/SBIN\nAxis Bank"),
        500.0, inn, "Axis Bank", "9900", acc, "Priya Sharma", "634512340011")

    // ---- Federal / Scapia ----
    @Test fun federalUpi() = check(
        sms("AD-FEDBNK-S", "Rs 240.00 debited via UPI on 12-12-2026 14:33:10 to VPA swiggy.stores@axb.Ref No 634512340012.Small txns?Use UPI Lite!-Federal Bank"),
        240.0, out, "Federal Bank", null, acc, "Swiggy Stores", "634512340012", vpa = "swiggy.stores@axb")

    @Test fun scapiaCard() = check(
        sms("VM-FEDSCP-S", "Hi, txn of ₹1,250.00 at INDIGO on your Scapia Federal credit card ending in 2211 on 12-12-2026 was successful. Not you? Call 08044745800"),
        1250.0, out, "Scapia", "2211", cc, "Indigo")

    @Test fun scapiaNotification() = check(
        app("cards.scapia.android", "Payment successful", "You spent ₹320 at Third Wave Coffee using your Scapia credit card"),
        320.0, out, "Scapia", null, cc, "Third Wave Coffee")

    // ---- slice ----
    @Test fun slice() = check(
        sms("JD-SLCEIT-S", "Rs. 99 sent from a/c xx5566 to KIRANA MART on 12-Dec-26 (UPI Ref: 634512340013). Not you? Call 08048329999 - slice"),
        99.0, out, "Slice", "5566", acc, "Kirana Mart", "634512340013")

    // ---- UPI app notifications ----
    @Test fun phonepePaid() = check(
        app("com.phonepe.app", "Paid ₹20 to Ramesh Tea Stall", "Debited from HDFC Bank XX1234"),
        20.0, out, "HDFC Bank", "1234", acc, "Ramesh Tea Stall")

    @Test fun phonepeReceived() = check(
        app("com.phonepe.app", "Payment received", "Priya Sharma has sent you ₹500"),
        500.0, inn, "PhonePe", null, AccountType.WALLET, "Priya Sharma")

    @Test fun paytmPaid() = check(
        app("net.one97.paytm", "₹60 paid to Metro Juice Centre", "Payment successful"),
        60.0, out, "Paytm", null, AccountType.WALLET, "Metro Juice Centre")

    // ---- special kinds ----
    @Test fun atm() = assertEquals(Kind.CASH_WITHDRAWAL, txn(sms("VM-HDFCBK-S", "Rs.2000 withdrawn from HDFC Bank Card x1234 at +MG ROAD ATM on 2026-12-12:14:33:10 Avl bal Rs.10000.00")).kind)

    @Test fun credBill() = assertEquals(Kind.CARD_BILL, txn(sms("VM-HDFCBK-S", "Sent Rs.12500.00\nFrom HDFC Bank A/C *1234\nTo CRED Club\nOn 12/12/26\nRef 634512340014")).kind)

    @Test fun refund() = check(
        sms("JD-ICICIT-S", "Dear Customer, refund of INR 499.00 from MYNTRA has been credited to your ICICI Bank Credit Card XX5006 on 12-DEC-26."),
        499.0, inn, "ICICI Bank", "5006", cc, "Myntra", kind = Kind.REFUND)

    @Test fun failedButReversed() {
        val p = txn(sms("AX-SBIUPI-S", "Your A/c X7788 is credited with Rs 45.00 as reversal of failed UPI txn Ref No 634512340007. Amount has been reversed -SBI"))
        assertEquals(Kind.REFUND, p.kind); assertEquals(inn, p.direction)
    }

    @Test fun trickyWording() {
        // Balance printed before the payment amount.
        assertEquals(24_000, txn(sms("AD-FEDBNK-S", "Avl Bal Rs 9,000.00. Rs 240.00 debited from A/c XX4455 at BOOK DEPOT -Federal Bank")).amountPaise)
        // Beneficiary account must not replace the user's own.
        assertEquals("1234", txn(sms("VM-HDFCBK-S", "Rs.700.00 debited from HDFC Bank A/c XX1234 and credited to a/c XX8888 (UPI Ref No 634512340020)")).account?.last4)
        // Autopay that already happened counts, unlike the reminder.
        val auto = txn(sms("VM-HDFCBK-S", "Rs.649.00 has been debited from your HDFC Bank Card 4321 for NETFLIX autopay mandate"))
        assertEquals(64_900, auto.amountPaise); assertEquals("Netflix", auto.counterparty)
        // Phone number that looks like a 12 digit reference.
        assertNull(txn(sms("AX-AXISBK-S", "Spent INR 90\nAxis Bank Card no. XX3344\n12-12-26 14:33:10 IST\nCHAI POINT\nNot you? SMS BLOCK 3344 to 919951860002")).ref)
        // Large amounts with Indian commas.
        assertEquals(12_34_567_89L, txn(sms("AX-AXISBK-S", "INR 12,34,567.89 debited\nA/c no. XX9900\n12-12-26, 14:33:10\nNEFT\nAxis Bank")).amountPaise)
        // A declined payment that mentions a spend.
        ignored(sms("VM-SBICRD-S", "Your transaction of Rs.500.00 at UBER on SBI Credit Card ending 6677 has been declined"))
        // Card bill due reminders are not payments.
        ignored(sms("VM-SBICRD-S", "Payment of Rs.4,500.00 for your SBI Credit Card ending 6677 is due on 28-12-26. Pay now"))
        ignored(sms("VM-HDFCBK-S", "Reminder: Rs 199 will be auto debited on 15-12-26 from card 4321 for SPOTIFY"))
    }

    // ---- must be ignored ----
    @Test fun ignores() {
        ignored(sms("VM-HDFCBK-S", "OTP is 123456 for txn of Rs 1250.00 at AMAZON on HDFC Bank card ending 4321. Valid till 14:40. Do not share OTP"))
        ignored(sms("VM-HDFCBK-S", "123456 is your OTP for Rs.1250.00 at AMAZON on card XX4321"))
        ignored(sms("AX-AXISBK-S", "Transaction of INR 500 at UBER on Axis Bank Card no. XX3344 declined due to insufficient balance"))
        ignored(sms("JD-ICICIT-S", "Your ICICI Bank Credit Card XX5006 statement is sent to your email. Total amount due Rs 12,500.00, minimum due Rs 625.00. Due date 28-Dec-26"))
        ignored(sms("VM-HDFCBK-S", "Rs.649.00 will be debited from your HDFC Bank Card 4321 on 15-12-26 for NETFLIX autopay mandate"))
        ignored(sms("VM-HDFCBK-P", "Pre-approved loan of Rs 5,00,000 credited in 10 seconds! Apply now"))
        ignored(sms("VM-HDFCBK-S", "Avl bal in HDFC Bank A/c XX1234 as on 12-DEC-26 is INR 1,20,345.67"))
        ignored(sms("+919876543210", "Rs.5000 credited to your HDFC Bank A/c XX1234. Click here to confirm"))
        ignored(sms("VM-SWIGGY-S", "Your order of Rs 499 has been received and is being prepared"))
        ignored(app("com.google.android.apps.messaging", "Ramesh", "I sent Rs 500 to your HDFC account"))
        ignored(app("com.phonepe.app", "Ramesh has requested ₹500", "Tap to pay"))
        ignored(app("com.phonepe.app", "Win up to ₹500 cashback", "Pay your electricity bill now"))
        ignored(mail("offers@hdfcbank-rewards.com", "Rs 500 debited", "Rs 500.00 has been debited from account 1234"))
        ignored(mail("alerts@hdfcbank.net", "Your statement is ready", "Your credit card statement. Total amount due: Rs 12,500.00. Payment due date 28-12-2026"))
    }

    @Test fun rcsFromBankCounts() = assertEquals(out, txn(app("com.google.android.apps.messaging", "HDFC Bank", "Sent Rs.150.00\nFrom HDFC Bank A/C *1234\nTo ZOMATO\nOn 12/12/26\nRef 634512345678")).direction)

    @Test fun unreadableIsSurfaced() = assertIs<ParseResult.Unclear>(parser.parse(sms("VM-HDFCBK-S", "Alert: transaction for Rs 900 on HDFC Bank A/c XX1234 processed")).let {
        if (it is ParseResult.Txn) parser.parse(sms("VM-HDFCBK-S", "Alert: Rs 900 transfer on HDFC Bank A/c XX1234 processed")) else it
    })

    @Test fun html() = assertEquals("Rs.45.00 has been debited\nfrom account 1234 & more",
        TextTools.htmlToText("<html><head><style>p{color:red}</style></head><body><p>Rs.45.00&nbsp;has been <b>debited</b></p><td>from account 1234 &amp; more</td></body></html>"))
}
