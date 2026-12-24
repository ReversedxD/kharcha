package app.kharcha.core

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs

/**
 * Reads one message and says whether money moved.
 *
 * It works on phrases ("debited", "spent on", "to VPA") instead of one template per bank, because banks reword
 * their alerts often. If a message looks like a payment but cannot be read, the result is Unclear so that the
 * app can ask, and nothing is lost silently.
 */
class Parser(private val zone: ZoneId = ZoneId.of("Asia/Kolkata")) {

    fun parse(m: RawMessage): ParseResult {
        val trust = Senders.trust(m)
        if (!trust.trusted) return ParseResult.Ignored("sender is not a bank or payment app")

        val body = TextTools.clean(m.body)
        // In SMS and chat the title is only the sender. In app notifications and email it carries content.
        val titleUseful = m.source == Source.EMAIL || (m.source == Source.APP && m.sender !in Senders.messagingApps)
        val full = if (titleUseful && m.title.isNotBlank()) TextTools.clean(m.title) + "\n" + body else body
        val text = if (m.source == Source.EMAIL) emailCore(full) else full.take(1200)

        val amounts = amounts(text)
        if (amounts.isEmpty()) return ParseResult.Ignored("no amount")
        nonTransaction(text)?.let { return ParseResult.Ignored(it) }

        val dir = direction(text)
        val account = account(text, trust)
        // Shops, telecoms and insurers text about money too. An unknown sender must describe a numbered account.
        if (m.source == Source.SMS && trust.bank == null && !trust.wallet &&
            (!acct.containsMatchIn(text) || !Regex("(?i)\\b(debited|credited|withdrawn|spent)\\b").containsMatchIn(text) || !Regex("(?i)\\b(a/?c|acct|card)\\b|x{2,}\\d").containsMatchIn(text))
        ) return ParseResult.Ignored("sender is not a known bank")
        if (dir == null) {
            return if (looksFinancial(text) && account?.last4 != null) ParseResult.Unclear("Could not tell if money came in or went out")
            else ParseResult.Ignored("no payment wording")
        }
        // Shops also text about money ("order of Rs 499 received"). Without a bank or an account it is not an alert.
        if (account == null) return ParseResult.Ignored("no bank or account mentioned")

        // Adverts say "reward points on every ₹150 spent". A real alert names a card, an account or a reference.
        if (m.source == Source.EMAIL && !acct.containsMatchIn(text) && ref(text) == null && kind(text, dir.direction, account, null, null) != Kind.CARD_BILL) {
            return ParseResult.Ignored("no account number or reference")
        }

        val amount = pickAmount(amounts, dir.at) ?: return ParseResult.Unclear("Could not find the amount")
        if (amount.paise <= 0) return ParseResult.Ignored("zero amount")

        val vpa = vpa(text)
        // Scapia emails list "Merchant" and the name on separate lines, which the shortened text loses.
        val merchantLine = if (m.source == Source.EMAIL) Regex("(?im)^merchant:?\\s*\\n?\\s*([^\\n]{2,60})$").find(full)?.groupValues?.get(1)?.let(TextTools::prettyName) else null
        val name = merchantLine ?: counterparty(text, dir.direction, vpa)
        return ParseResult.Txn(
            Parsed(
                amountPaise = amount.paise,
                currency = amount.currency,
                direction = dir.direction,
                kind = kind(text, dir.direction, account, name, vpa),
                account = account,
                counterparty = name,
                vpa = vpa,
                ref = ref(text),
                time = time(text, m.receivedAt),
                viaUpi = vpa != null || account.type == AccountType.CREDIT_CARD && account.bank in setOf("Slice", "Scapia RuPay") || // cards that pay over UPI
                    Regex("(?i)\\bUPI\\b").containsMatchIn(text) || (trust.wallet && m.source == Source.APP),
            )
        )
    }

    // ---------- what to ignore ----------

    private val done = Regex(
        "(?i)\\b(has been|have been|is|was|were|been)\\s+(successfully\\s+)?(debited|credited|received|sent|paid|deposited|withdrawn|refunded|reversed|used)|" +
            "\\b(debited|credited|spent|sent|withdrawn|deposited)\\b"
    )

    private fun nonTransaction(raw: String): String? {
        val t = raw.replace(Regex("(?i)\\bwithout (an? )?(OTP|PIN)(/(OTP|PIN))?|\\bPIN/OTP\\b"), " ")
        fun has(p: String) = Regex("(?is)$p").containsMatchIn(t)
        val isDone = done.containsMatchIn(t.replace(Regex("(?i)\\b(will|shall|to|would) be (auto[- ]?)?(debited|credited|deducted)"), " "))
        val reversed = Regex("(?i)\\b(reversed|refunded|refund (of|has|is)|credited back|reversal)\\b")
            .containsMatchIn(t.replace(Regex("(?i)\\b(will|shall|would|should|may) (\\w+ )?be (credited back|refunded|reversed)"), " "))
        return when {
            has("\\bstatement\\b[^\\n]{0,40}\\b(is|has been|was) (sent|generated|ready)\\b|\\bmin(imum)?\\b[^\\n]{0,40}\\bis due (by|on)\\b") -> "bill statement"
            has("\\bis (pending|being processed|under process)\\b") && !has("\\bsuccessful") -> "pending payment"
            has("\\binto\\b[^.\\n]{0,20}\\bEMIs?\\b") && !has("\\b(successful|spent|debited|credited|has been used)\\b") -> "EMI offer"
            has("\\b(converted|conversion)\\b[^.]{0,20}\\bEMI\\b") -> "EMI conversion"
            has("\\b(credit|spend(ing)?|txn|transaction) limit\\b[^\\n]{0,90}\\b(from|to) (rs|inr|₹)|\\bspends\\b[^\\n]{0,60}\\blimit on\\b") && !isDone -> "limit change"
            has("\\bstanding instructions?\\b[^\\n]{0,80}\\b(cancelled|activated|registered|set)\\b") -> "mandate setup"
            has("\\bto receive your refund\\b") -> "refund details needed"
            has("received an? (\\S+ )?request\\b") -> "payment request"
            has("\\bOTP\\b[^.]{0,30}\\b(is|for)\\b|\\bis (your |the )?(OTP|one[- ]time password|verification code)|\\bOTP\\s*[:=]?\\s*\\d{4,8}") -> "OTP"
            !reversed && has("\\b(declined|failed|unsuccessful|not successful|could not be (processed|completed)|insufficient (funds|balance)|was rejected|not been processed)\\b") -> "failed payment"
            has("\\b(has requested|have requested|is requesting|requested (money|rs|inr|₹)|collect request|payment request)") -> "payment request"
            has("\\bpoints?\\b[^.]{0,20}\\bcredited\\b") && !has("a/?c|account") -> "reward points"
            !isDone && !has(SUCCESS) && has("\\b(will be|to be|shall be)\\s+(auto[- ]?)?(debited|deducted|charged|credited)|\\bscheduled\\b|\\bupcoming\\b") -> "future payment"
            !has("payment[^.]{0,60}(received|credited)|received[^.]{0,30}payment") && !isDone &&
                has("\\b(total|min(imum)?)\\.? (amt|amount|amnt)?\\s*(due|payable)|\\bstatement\\b|\\bdue (date|on|by)\\b|\\bis due\\b|\\boverdue\\b|\\bpay now\\b") -> "bill reminder"
            !isDone && !has("mandate\\) success") && has("\\bmandate\\b|\\bautopay\\b[^.]{0,40}(set|created|registered|activated|cancelled|revoked)") -> "mandate setup"
            !isDone && !has(SUCCESS) && has("\\b(offer|pre-?approved|eligible|apply now|win|voucher|up ?to (rs|inr|₹)|cashback (of )?(up ?to|on)|loan of|discount|limit (has been |is )?(increased|enhanced)|hurry)\\b") -> "promotion"
            else -> null
        }
    }

    private fun looksFinancial(t: String) = Regex("(?i)\\b(txn|transaction|payment|transfer|purchase|debit|credit)\\b").containsMatchIn(t)

    // ---------- amount ----------

    private class Amount(val paise: Long, val currency: String, val at: Int)

    private val rupee = Regex("(?i)(?:₹|(?<![A-Za-z])(?:rs|inr)\\b\\.?|(?<![A-Za-z])(?:rs|inr)\\.?(?=\\d))\\s*:?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)")
    private val bare = Regex("(?i)\\b(?:debited|credited)\\s+(?:by|with|for)\\s+(\\d[\\d,]*(?:\\.\\d{1,2})?)")
    private val foreign = Regex("\\b(USD|EUR|GBP|AED|SGD|THB|JPY|MYR|IDR|VND|LKR|CHF|AUD|CAD|HKD|NZD|SAR|QAR|OMR|TRY)\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)")
    private val notTheAmount = Regex(
        "(?i)(bal(ance)?|lmt|limit|outstanding|due|avl|available|fee|gst|up ?to|minimum|above|below|less than|more than)\\W*(is|of|:|now|in a/?c[^.]{0,12}|for a/?c[^.]{0,12})?\\W*$"
    )

    private fun amounts(t: String): List<Amount> {
        val out = ArrayList<Amount>()
        fun add(num: String, cur: String, at: Int) {
            val before = t.substring(maxOf(0, at - 32), at)
            if (notTheAmount.containsMatchIn(before)) return
            toPaise(num)?.let { out += Amount(it, cur, at) }
        }
        rupee.findAll(t).forEach { add(it.groupValues[1], "INR", it.range.first) }
        bare.findAll(t).forEach { add(it.groupValues[1], "INR", it.groups[1]!!.range.first) }
        foreign.findAll(t).forEach { add(it.groupValues[2], it.groupValues[1], it.range.first) }
        return out.sortedBy { it.at }
    }

    private fun toPaise(s: String): Long? {
        val c = s.replace(",", "")
        val parts = c.split('.')
        val whole = parts[0].toLongOrNull() ?: return null
        if (whole > 1_000_000_000L) return null
        val frac = parts.getOrNull(1)?.padEnd(2, '0')?.toLongOrNull() ?: 0
        return whole * 100 + frac
    }

    private fun pickAmount(a: List<Amount>, verbAt: Int): Amount? {
        val near = a.minByOrNull { abs(it.at - verbAt) } ?: return null
        // "USD 12.00 (INR 1,010.40)": prefer rupees if the alert gives both.
        if (near.currency != "INR") a.firstOrNull { it.currency == "INR" && abs(it.at - near.at) < 40 }?.let { return it }
        return near
    }

    // ---------- direction ----------

    private class Dir(val direction: Direction, val at: Int)

    private val outWords = Regex(
        "(?i)\\b(debited|spent|withdrawn|withdrawal|deducted|charged|you('ve| have)? (sent|paid)|sent|paid|purchase of|" +
            "used for (a )?(transaction|txn|payment)|(transaction|txn)( alert)?( of| for)?(?=\\s*(rs|inr|₹|usd|eur))|" +
            "thank you for using|your (payment|transaction) (on \\d|was successful)|mandate\\) success|payment of (rs\\.?|inr|₹)?\\s*[\\d,.]+ (to|at|made|was successful|is successful|successful)|payment (successful|to))\\b"
    )
    private val inWords = Regex(
        "(?i)\\b(credited|received|deposited|refunded|refund|reversed|reversal|(paid|sent) you|added to your|payment [^.\\n]{0,50}?(received|credited))\\b"
    )

    private fun direction(t: String): Dir? {
        val o = outWords.find(t)
        val i = inWords.find(t)
        val billPaid = Regex("(?is)payment (of )?[^.\\n]{0,40}?(has been |is |was )?(received|credited)").find(t)
        if (billPaid != null && (o == null || billPaid.range.first <= o.range.first)) return Dir(Direction.IN, billPaid.range.first)
        if (o == null && i == null) return null
        if (o == null) return Dir(Direction.IN, i!!.range.first)
        if (i == null) return Dir(Direction.OUT, o.range.first)
        // "Ravi paid you Rs 500": both match at the same spot.
        if (Regex("(?i)(paid|sent) you\\b").matchesAt(t, i.range.first)) return Dir(Direction.IN, i.range.first)
        // "debited ... SWIGGY credited" is money out: the first verb describes the user's own account.
        // A refund notice may mention the original spend first, so refunds win.
        val undone = Regex("(?i)\\b((has been|have been|is|was|been|amount) (successfully )?(refunded|reversed)|refunded by|transaction reversed|credited back)\\b").find(t)
        if (undone != null) {
            val r = undone
            return Dir(Direction.IN, r.range.first)
        }
        return if (o.range.first < i.range.first) Dir(Direction.OUT, o.range.first) else Dir(Direction.IN, i.range.first)
    }

    // ---------- account ----------

    private val acct = Regex(
        "(?i)(?<![a-z])(a/?c|acct|account|card|bank(?=\\s+[x*])|[cd]c(?=\\s+\\d{4}\\b))(?:\\s*(?:no|num|number|ending|ends|with|in|is))*[\\s.:-]*[x*•.]*\\s?(\\d{3,18})(?!\\d)(?![,.]\\d)"
    )

    private fun account(t: String, trust: Senders.Trust): Account? {
        val hit = acct.find(t.replace(Regex("\\b\\d{4}[ -]?[Xx*]{4}[ -]?[Xx*]{4}[ -]?(?=\\d{4}\\b)"), "XX"))
        val fastag = Regex("(?i)\\btoll paid\\b|\\bfastag\\b[^\\n]{0,40}\\b(credited|against|recharged)\\b").containsMatchIn(t) && trust.bank != null && !Regex("(?i)credit\\s?card").containsMatchIn(t)
        var bank = trust.bank?.takeIf { !trust.wallet } ?: Senders.bankFromText(t)
        if (bank == "Scapia" || bank == "Federal Bank" && t.contains("scapia", true)) bank = when {
            Regex("(?i)\\brupay\\b").containsMatchIn(t) -> "Scapia RuPay"
            Regex("(?i)\\bvisa\\b").containsMatchIn(t) -> "Scapia Visa"
            else -> "Scapia"
        }
        if (fastag) return Account("$bank FASTag", null, AccountType.WALLET)
        val creditCard = Regex("(?i)credit\\s?card").containsMatchIn(t)
        val debitCard = Regex("(?i)debit\\s?card|\\bATM\\b|\\bBLOCK DC\\b|\\bwithdrawn\\b").containsMatchIn(t)
        if (hit == null) {
            if (trust.wallet) return Account(bank ?: trust.bank, null, if (bank == null) AccountType.WALLET else if (creditCard) AccountType.CREDIT_CARD else AccountType.BANK)
            if (bank == null) return null
            return Account(bank, null, if (creditCard || bank == "SBI Card") AccountType.CREDIT_CARD else AccountType.BANK)
        }
        val word = hit.groupValues[1].lowercase()
        val isCard = word in setOf("card", "cc", "dc")
        val type = if (bank == "SBI Card" || creditCard && Regex("(?i)credit card (account|a/c)").containsMatchIn(t) || (isCard && word != "dc" && !(debitCard && word != "cc")) || (creditCard && !isCard && trust.wallet)) AccountType.CREDIT_CARD else AccountType.BANK
        // A debit card spends from the bank account, whose own number is different. The store fills that in.
        if (isCard && type == AccountType.BANK) return Account(bank, null, type)
        return Account(bank, hit.groupValues[2].takeLast(4), type)
    }

    // ---------- reference, VPA, counterparty ----------

    private val refAfterWord = Regex(
        "(?i)\\b(?:upi|imps|rrn|utr|ref|refno|reference|txn|transaction)(?:[\\s.:#/()-]*(?:upi|ref|reference|no|number|num|id|is|transaction|txn|p2[amp]|rrn))*[\\s.:#/()-]*(\\d{12})(?!\\d)"
    )
    private val utr = Regex("\\b(?:UTR|NEFT|RTGS)[\\s.:#/-]*(?:(?:Cr|Dr|No|Ref)[\\s.:#/-]*)*([A-Z]{4}[A-Z0-9]{12,18})\\b")

    private val imps = Regex("(?i)\\bIMPS\\s*-[^\\n]{1,60}-\\s*(\\d{12})\\b")

    private fun ref(t: String): String? = imps.find(t)?.groupValues?.get(1) ?: refAfterWord.find(t)?.groupValues?.get(1) ?: utr.find(t)?.groupValues?.get(1)

    private val vpaRe = Regex("(?<![\\w.@-])([A-Za-z0-9][\\w.\\-]{1,80}@[A-Za-z][A-Za-z0-9]{1,20})(?![\\w@]|\\.(?:com|in|net|co|org|bank|cards)\\b)")

    /** HDFC hides most of the UPI ID: "*deja@okaxis". The star is kept, because what follows is not a name. */
    private val hiddenVpa = Regex("(?<![\\w@])\\*+([\\w.\\-]{2,12}@[A-Za-z][A-Za-z0-9]{1,20})(?![\\w@])")

    private fun vpa(t: String): String? = hiddenVpa.find(t)?.let { "*" + it.groupValues[1].lowercase() } ?: vpaRe.find(t)?.groupValues?.get(1)?.lowercase()

    private val stop = "(?=\\s+(?:on|dated|via|using|from|ref|refno|upi|avl|avbl|info|at \\d|with|towards|was|is|has|successful|for|through|by|bal)\\b|\\s*[.;(\\n]|\\s*-\\s*(?:not|sbi|if)|\\s*,\\s|\\s*$)"
    private val nameRe = "([A-Za-z0-9_+][A-Za-z0-9 &'._*/@+-]{1,60}?)"

    private fun counterparty(t: String, d: Direction, vpa: String?): String? {
        val patterns = if (d == Direction.OUT) listOf(
            "\\byour $nameRe bill, set up through",
            "\\bVPA\\s+\\S+@\\w+\\s*\\(\\s*([^()\\n]{2,60})\\)",
            "UPI/P2[AMP]/\\d{12}/$nameRe\\s*(?:\\n|/|$)",
            "\\bUPI-\\d{9,}-$nameRe(?=\\.?\\s+(?:to dispute|not you|if not|the available)|\\.?\\s*(?:\\n|$))",
            "(?m)^To:?\\s+([^\\n]{2,60})$",
            "(?m)^For\\s+([^\\n]{2,60})$",
            "\\btransaction of (?:rs\\.?|inr|₹)\\s*[\\d,.]+ on $nameRe is successful",
            "\\bspent (?:using|on|from) [^\\n]*? on \\d{1,2}-\\w{3}-\\d{2,4} (?:on|at) $nameRe(?=\\.?\\s+avl)",
            "\\b(?:at|to)\\s+(?!vpa|a/?c)((?:(?!\\s+on\\s)[A-Za-z0-9 &'._*/@+-]){2,60}?)[\\s.]*\\s+on\\s+\\d{1,4}[-/]",
            "(?:to|at)\\s+(?:VPA\\s+)?[\\w.\\-]+@[A-Za-z][A-Za-z0-9]++(?: *\\(| +)(?!(?:on|by|via|ref|upi)\\b)$nameRe\\)?$stop",
            "\\bInfo\\b:?\\s*$nameRe(?=\\.?\\s+(?:the available|avl)|\\s*[.\\n]|\\s*$)",
            ";\\s*$nameRe\\s+credited",
            "\\btrf to\\s+$nameRe$stop",
            "\\bspent (?:using|on|from) [^.\\n]*? on \\d{1,2}-\\w{3}-\\d{2,4} (?:on|at) $nameRe$stop",
            "\\bfor\\s+(?!rs|inr|your|the)$nameRe\\s+(?:autopay|e-?mandate|mandate|subscription)\\b",
            "\\bat\\s+(?!\\d+\\b)$nameRe$stop",
            "\\b(?:sent|paid|transferred|payment)\\b[^.\\n]{0,60}?\\bto\\s+$nameRe$stop",
            "\\btowards\\s+$nameRe(?:\\s+umrn\\b|\\s*:|$stop)",
            "\\btowards\\s+([A-Za-z][A-Za-z0-9 &'.]{1,40})(?![A-Za-z0-9])",
            "\\bto\\s+(?!block|report|your|a/?c|stop|know|dispute)$nameRe$stop",
        ) else listOf(
            "UPI/P2[AMP]/\\d{12}/$nameRe\\s*(?:\\n|/|$)",
            "(?:from|by)\\s+(?:VPA\\s+)?[\\w.\\-]+@[A-Za-z][A-Za-z0-9]++(?: *\\(| +)(?!(?:on|by|via|ref|upi)\\b)$nameRe\\)?$stop",
            "\\b(?:sender|from|by)\\s*:?\\s*$nameRe\\s*\\(VPA",
            "\\bVPA\\s+\\S+@\\w+\\s*\\(\\s*([^()\\n]{2,60})\\)",
            "\\bIMPS\\s*-\\s*$nameRe\\s*-\\s*\\d",
            "\\bACH\\s+C-\\s*$nameRe(?:-|\\s+A-|$stop)",
            "(?m)^$nameRe(?:\\s+merchant)?\\s+refund of (?:rs|inr|₹)",
            "\\btransaction at $nameRe$stop",
            "\\bNEFT\\s*Cr-[A-Z0-9]+-$nameRe(?:-|$stop)",
            "$nameRe\\s+(?:has |have )?(?:paid|sent) you",
            "\\b(?:from|by)\\s+(?!a/?c|your|rs|inr|upi|\\d)$nameRe$stop",
            "\\brefund[^.\\n]{0,40}?\\b(?:from|by|at)\\s+$nameRe$stop",
        )
        for (p in patterns) {
            val raw = Regex("(?i)$p").find(t)?.groupValues?.get(1) ?: continue
            if (raw.contains('@') || isNoise(raw) || Regex("(?i)^\\d{1,2}[-/ ](\\d|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)").containsMatchIn(raw)) continue
            // Axis card alerts and others print a bare date or time where a name could be.
            if (Regex("^[\\d\\s:/-]+$").matches(raw)) continue
            TextTools.prettyName(raw)?.let { return it }
        }
        if (d == Direction.OUT) {
            axisCardLine(t)?.let { return it }
            Regex("(?i)\\bto\\s+(?:bank\\s+)?a(?:/?c|ccount)\\b[^\\d\\n.]{0,14}(\\d{3,18})").find(t)?.let { return "Account " + it.groupValues[1].takeLast(4) }
        }
        return vpa?.let(TextTools::nameFromVpa)
    }

    private fun isNoise(s: String) = Regex(
        "(?i)^((your|you|a/?c|acct|account|card|upi|vpa|using|our|block|dispute|report|sms|hdfc bank|icici bank|axis bank|federal bank|sbi)\\b.*|" +
            "(us|the|slice|bank|call)|the (bank|merchant|card|slice)\\b.*|bank (a/?c|account)\\b.*|call (us|on|customer|\\d).*|merchant)"
    ).matches(s.trim()) && !Regex("(?i)credit card (bill|payment)").containsMatchIn(s)

    /** Axis card SMS is one field per line: Spent / card / date / MERCHANT / limit. */
    private fun axisCardLine(t: String): String? {
        val lines = t.lines()
        val i = lines.indexOfFirst { Regex("^\\d{2}-\\d{2}-\\d{2,4},? \\d{2}:\\d{2}(:\\d{2})?( IST)?$").matches(it) }
        val next = lines.getOrNull(i + 1) ?: return null
        return if (i >= 0 && !Regex("(?i)^(avl|not you|upi/|axis)").containsMatchIn(next)) TextTools.prettyName(next) else null
    }

    // ---------- kind ----------

    private fun kind(t: String, d: Direction, a: Account, name: String?, vpa: String?): Kind {
        fun has(p: String) = Regex("(?is)$p").containsMatchIn(t)
        if (d == Direction.IN) return when {
            has("\\b(refund(ed)?|reversed|reversal|credited back)\\b") -> Kind.REFUND
            a.type == AccountType.WALLET && has("\\bfastag\\b") -> Kind.SELF_TRANSFER // a top-up; the tolls are the spending
            a.type == AccountType.CREDIT_CARD && has("\\b(re)?payment\\b") -> Kind.CARD_BILL
            a.type == AccountType.CREDIT_CARD && !has("\\b(cash ?back|reward)") -> Kind.REFUND
            else -> Kind.NORMAL
        }
        return when {
            has("\\b(withdrawn|ATM( cash)? withdrawal|cash withdrawal)\\b") -> Kind.CASH_WITHDRAWAL
            vpa?.startsWith("cred.club") == true || Regex("(?i)cred club|credit card (bill|payment)|(hdfc|icici|sbi|axis) cards?$|cc payment").containsMatchIn(name ?: "") -> Kind.CARD_BILL
            has("credit ?card (bill|payment)") && a.type != AccountType.CREDIT_CARD -> Kind.CARD_BILL
            else -> Kind.NORMAL
        }
    }

    // ---------- time ----------

    private val iso = Regex("\\b(\\d{4})-(\\d{2})-(\\d{2})[ :T](\\d{2}):(\\d{2})")
    private val dmy = Regex("\\b(\\d{2})[-/](\\d{2})[-/](\\d{2,4}),?(?: at)? (\\d{2}):(\\d{2})(?::\\d{2})?(?! ?[ap]m)", RegexOption.IGNORE_CASE)

    private fun time(t: String, received: Long): Long {
        val n = iso.find(t)?.groupValues?.drop(1)?.map { it.toInt() }
            ?: dmy.find(t)?.groupValues?.drop(1)?.map { it.toInt() }?.let { listOf(if (it[2] < 100) 2000 + it[2] else it[2], it[1], it[0], it[3], it[4]) }
            ?: return received
        val ms = runCatching { LocalDateTime.of(n[0], n[1], n[2], n[3], n[4]).atZone(zone).toInstant().toEpochMilli() }.getOrNull() ?: return received
        // Trust the printed time only if it sits close to when the message came.
        return if (ms <= received + 10 * 60_000L && ms >= received - 3 * 86_400_000L) ms else received
    }

    // ---------- email ----------

    /** Bank emails carry long footers about OTPs, offers and fraud. Keep only the text around the payment sentence. */
    private fun emailCore(t: String): String {
        val flat = t.replace('\n', ' ')
        val verbs = Regex("(?i)\\b(debited|credited|spent|used for|thank you for using|received|withdrawn|refund(ed)?|reversed|paid|sent|declined|transaction of|txn of|due)\\b")
        val hit = rupee.findAll(flat).plus(foreign.findAll(flat)).sortedBy { it.range.first }.firstOrNull { m ->
            verbs.containsMatchIn(flat.substring(maxOf(0, m.range.first - 160), minOf(flat.length, m.range.last + 160)))
        } ?: return flat.take(600)
        return flat.substring(maxOf(0, hit.range.first - 200), minOf(flat.length, hit.range.last + 380))
    }

    private companion object {
        const val SUCCESS = "\\b(success|successful(ly)?|thank you for using|paid|spent|payment (of|to)|received)\\b"
    }
}
