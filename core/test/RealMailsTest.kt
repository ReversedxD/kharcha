package app.kharcha.core

import kotlin.test.*

/** Email layouts seen in a real mailbox in 2026. Every name, number and amount is made up. */
class RealMailsTest {
    private val parser = Parser()
    private fun check(from: String, subject: String, body: String, rupees: Int, name: String?, bank: String, last4: String?, type: AccountType, dir: Direction = Direction.OUT, kind: Kind = Kind.NORMAL) {
        val r = parser.parse(mail(from, subject, body)); val p = (r as? ParseResult.Txn)?.parsed ?: fail("$r for $body")
        assertEquals(rupees * 100L, p.amountPaise); assertEquals(name, p.counterparty); assertEquals(Account(bank, last4, type), p.account); assertEquals(dir, p.direction); assertEquals(kind, p.kind)
    }
    private val foot = "\nIf you did not authorize this transaction, please report it immediately at:\na. Calling in India (Toll Free): 1800 1600 / 1800 2600\nc. Or SMS 'BLOCK UPI' to 7308080808.\nWe're here to help you in every step of the way.\nWarm regards,\nHDFC Bank\nFor more details on Service charges and Fees, click here."

    @Test fun hdfcUpi() {
        val body = "Dear Customer,\nGreetings from HDFC Bank!\nRs.80.00 is debited from your account ending 1234 towards VPA %s (%s) on 12-12-26.\nUPI transaction reference no.: 634512345004.$foot"
        check("alerts@hdfcbank.bank.in", "❗ You have done a UPI txn. Check details!", body.format("q12345678@ybl", "SURESH KUMAR"), 80, "Suresh Kumar", "HDFC Bank", "1234", AccountType.BANK)
        check("alerts@hdfcbank.bank.in", "❗ You have done a UPI txn. Check details!", body.format("******6789@ptys", "RAVI TEA STALL ."), 80, "Ravi Tea Stall", "HDFC Bank", "1234", AccountType.BANK)
        check("alerts@hdfcbank.bank.in", "❗ You have done a UPI txn. Check details!", body.format("tkt@ybl", "REFUNDED TICKETS LTD"), 80, "Refunded Tickets Ltd", "HDFC Bank", "1234", AccountType.BANK)
    }

    @Test fun hdfcCredit() = check("alerts@hdfcbank.bank.in", "View: Account update for your HDFC Bank A/c",
        "Dear Customer,\nGreetings from HDFC Bank!\nWe're writing to inform you that Rs.90.00 has been successfully credited to your HDFC Bank account ending in 1234.\nTransaction Details:\na. Date: 12-12-26\nb. Sender: RAVI KUMAR (VPA: ravi@okaxis)\nc. UPI Reference No.: 634512345005\nNeed help?", 90, "Ravi Kumar", "HDFC Bank", "1234", AccountType.BANK, Direction.IN)

    @Test fun hdfcCards() {
        check("alerts@hdfcbank.bank.in", "A payment was made using your Credit Card", "Dear Customer,\nGreetings from HDFC Bank.\nWe would like to inform you that Rs. 500.00 has been debited from your HDFC Bank Credit Card ending 4321 towards BIG STORE on 12 Dec, 2026 at 14:30:05.\nTo check your available balance, outstanding amount, or view recent transactions, you may use:\nMyCards:https://mycards.hdfcbank.com", 500, "Big Store", "HDFC Bank", "4321", AccountType.CREDIT_CARD)
        check("alerts@hdfcbank.bank.in", "A charge just happened on your Credit Card without OTP", "Dear Customer,\nThank you for using your HDFC Bank Card XX4321 for Rs. 500.00 at BIG STORE on 12-12-2026 14:30:05.\nAuthorization code: 012345\nPlease note that this transaction was completed without OTP/PIN.\nImportant:\nIf you did not authorize this transaction, please act now.", 500, "Big Store", "HDFC Bank", "4321", AccountType.CREDIT_CARD)
        check("alerts@hdfcbank.bank.in", "View: Account update for your HDFC Bank A/c", "Dear Customer,\nGreetings from HDFC Bank!\nYour NETFLIX bill, set up through E-mandate (Auto payment), has been successfully paid using your HDFC Bank Debit Card ending 8811.\nTransaction Details:\nAmount: INR 649.00\nDate: 12/12/2026\nMandate ID: abc123\nTo manage your e-mandates, please visit: https://x.hdfcbank.com\nIf Not You? To Block/Reissue, Call 18002586161/SMS BLOCK DC 8811 to 7308080808", 649, "Netflix", "HDFC Bank", null, AccountType.BANK)
    }

    @Test fun icici() {
        val b = "Dear Customer,\nYour ICICI Bank Credit Card XX7001 has been used for a transaction of INR 85.00 on Dec 12, 2026 at 02:30:05. Info: %s.\nThe Available Credit Limit on your card is INR 90,000.00 and Total Credit Limit is INR 1,00,000.00. The above limits are a total of the limits of all the Credit Cards issued to the primary card holder, including any supplementary cards.\nIn case you have not done this transaction, to report it please call on 18002662."
        check("credit_cards@icici.bank.in", "Transaction alert for your ICICI Bank Credit Card", b.format("UPI-634512345001-GOPAL SNACKS"), 85, "Gopal Snacks", "ICICI Bank", "7001", AccountType.CREDIT_CARD)
        check("credit_cards@icici.bank.in", "Transaction alert for your ICICI Bank Credit Card", b.format("AMAZON PAY IN E COMMERC"), 85, "Amazon Pay In E Commerc", "ICICI Bank", "7001", AccountType.CREDIT_CARD)
        check("credit_cards@icici.bank.in", "Payment received on your ICICI Bank Credit Card.", "Dear Customer, Dec 12, 2026\nGreetings from ICICI Bank!\nWe have received payment of INR 900.00 on your ICICI Bank Credit Card account 4315 XXXX XXXX 7001 on 12-Dec-26.\nLooking forward to more opportunities to be of service to you.", 900, null, "ICICI Bank", "7001", AccountType.CREDIT_CARD, Direction.IN, Kind.CARD_BILL)
    }

    @Test fun scapia() {
        val b = "Your transaction was successful!\nYour payment on 12-12-2026 at 02:30 PM using your Scapia Federal RuPay Credit Card ending in 2211 has been successfully processed.\nAmount\n₹90\nMerchant\nRAVI TEA\nWant to convert this transaction into EMI? Do it in just 3 easy steps on the Scapia app!\nNot you? Talk to us on the Scapia app or call 08044745800."
        check("noreply@federalbank.co.in", "Your transaction was successful", b, 90, "Ravi Tea", "Scapia RuPay", "2211", AccountType.CREDIT_CARD)
        check("noreply@federalbank.co.in", "Your transaction was successful", b.replace("Your payment on 12-12-2026 at 02:30 PM", "You've earned 10% rewards for your transaction on 12-12-2026 at 02:30 PM").replace(" has been successfully processed", "").replace("RuPay", "Visa"), 90, "Ravi Tea", "Scapia Visa", "2211", AccountType.CREDIT_CARD)
    }

    @Test fun advertsAreNotSpending() {
        assertFalse(Senders.email("x@offers.sbicard.com").trusted); assertFalse(Senders.email("x@mailers.hdfcbank.bank.in").trusted); assertTrue(Senders.email("alerts@hdfcbank.bank.in").trusted)
        assertIs<ParseResult.Ignored>(parser.parse(mail("x@sbicard.com", "Convert your txn. into easy EMI!", "Convert this\nyour transaction of ₹5,000 done on\n12 DEC 2026 into EMIs for 3 months or more. For all bookings, the Processing Fee will be 2%")))
    }

    @Test fun hiddenUpiIdIsNotAName() {
        val text = (parser.parse(sms("VM-HDFCBK-S", "Credit Alert!\nRs.900.00 credited to HDFC Bank A/c XX1234 on 12-12-26 from VPA *umar@okaxis (UPI 634512345005)", at(9, 0))) as ParseResult.Txn).parsed
        assertNull(text.counterparty); assertEquals("*umar@okaxis", text.vpa)
        assertEquals("From people", Categorizer.categorize(text, ""))
        val mail = (parser.parse(mail("alerts@hdfcbank.bank.in", "Account update", "We're writing to inform you that Rs.900.00 has been successfully credited to your HDFC Bank account ending in 1234.\na. Date: 12-12-26\nb. Sender: RAVI PRATAP KUMAR (VPA: ravi.kumar@okaxis)\nc. UPI Reference No.: 634512345005", at(9, 5))) as ParseResult.Txn).parsed
        // The email's name wins, whichever arrives first.
        for ((a, b) in listOf(text to mail, mail to text)) Ledger.merge(a, b).let { assertEquals("Ravi Pratap Kumar", it.counterparty); assertEquals("ravi.kumar@okaxis", it.vpa) }
        assertEquals(1L, Ledger.findDuplicate(mail, Source.EMAIL, listOf(LedgerEntry(1, text, setOf(Source.SMS))))?.id)
    }

    @Test fun printedNameBeatsGuess() {
        val sms = (parser.parse(sms("VM-HDFCBK-S", "Credit Alert!\nRs.900.00 credited to HDFC Bank A/c XX1234 on 12-12-26 from VPA rk99@okaxis (UPI 634512345005)")) as ParseResult.Txn).parsed
        assertEquals("Ravi Kumar", Ledger.merge(sms, sms.copy(counterparty = "Ravi Kumar")).counterparty)
        assertEquals("My Name", Ledger.merge(sms.copy(counterparty = "My Name"), sms.copy(counterparty = "Ravi Kumar")).counterparty)
    }

    @Test fun hiddenIdsLearnOnlyFromOnePerson() {
        val known = listOf("test.alpha@okaxis" to "Test Alpha", "test.bravo@ybl" to "Test Bravo")
        assertEquals(mapOf("*lpha@okaxis" to "Test Alpha"), Ledger.namesForHidden(setOf("*lpha@okaxis", "*lpha@ybl"), known))
        assertEquals(emptyMap(), Ledger.namesForHidden(setOf("*lpha@okaxis"), known + ("other.alpha@okaxis" to "Other Alpha")))
    }

    @Test fun rewardAdvertIsNotSpending() {
        for (from in listOf("x@mail.kotakalert.bank.in", "x@kotak.bank.in")) assertIs<ParseResult.Ignored>(parser.parse(mail(from, "No conditions! Upto 10 reward points on every ₹150 spent", "Limit: ₹2,00,000 | With your pre-approved Kotak League Credit Card")))
    }

    @Test fun sliceMail() = check("no-reply@slice.bank.in", "₹90 spent on your credit card", "Dear Ravi,\n₹90 spent on your slice credit card XX3344 via UPI.\nTransaction date\n12-Dec-26\nTo\nIDFC FASTAG RECHARGE\nUPI Ref no.\n634512345009\nRegards,\nTeam slice", 90, "Idfc Fastag Recharge", "Slice", "3344", AccountType.CREDIT_CARD)
}
