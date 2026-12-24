package app.kharcha.core

import kotlin.math.abs

/** What the ledger needs to know about a stored transaction to match new messages against it. */
data class LedgerEntry(
    val id: Long,
    val parsed: Parsed,
    /** Which channels have already reported this payment. */
    val sources: Set<Source>,
    /** The alerts it was read from. */
    val alerts: List<Alert> = emptyList(),
)

data class Alert(val source: Source, val text: String, val at: Long)

/**
 * One payment can arrive as an SMS, an email and an app notification. This merges them.
 *
 * With a UPI reference on both sides the answer is exact. Without one, a message may only join a payment that
 * the same channel has not reported yet, so two real Rs 20 teas stay two payments.
 */
object Ledger {
    private const val MIN = 60_000L
    private const val DAY = 86_400_000L

    fun findDuplicate(p: Parsed, source: Source, recent: List<LedgerEntry>, alert: Alert? = null): LedgerEntry? {
        if (p.ref != null) {
            recent.firstOrNull { it.parsed.ref == p.ref && it.parsed.direction == p.direction && it.parsed.amountPaise == p.amountPaise }?.let { return it }
        }
        if (alert != null) recent.filter { isSecondAlert(p, alert, it) }.minByOrNull { abs(it.parsed.time - p.time) }?.let { return it }
        // HDFC sends two different texts for one card payment.
        if (p.kind == Kind.CARD_BILL && p.direction == Direction.IN && p.account?.last4 != null) recent.firstOrNull {
            val q = it.parsed
            q.kind == Kind.CARD_BILL && q.direction == Direction.IN && q.amountPaise == p.amountPaise && q.ref == null && p.ref == null &&
                q.account?.last4 != null && p.account.compatibleWith(q.account) && abs(q.time - p.time) <= 3 * DAY
        }?.let { return it }
        return recent.asSequence()
            .filter { e ->
                val q = e.parsed
                source !in e.sources && Source.MANUAL !in e.sources &&
                    q.amountPaise == p.amountPaise && q.currency == p.currency && q.direction == p.direction &&
                    (q.ref == null || p.ref == null || q.ref == p.ref) &&
                    accountsAgree(p.account, q.account) &&
                    abs(q.time - p.time) <= window(source, e.sources, p, q)
            }
            .minByOrNull { abs(it.parsed.time - p.time) }
    }

    /**
     * Banks may text twice about one payment, in the same words (a repeat) or in different ones ("ALERT: Rs.649 spent
     * via Debit Card" and "Spent Rs.649 From Card"). Two real payments of one amount come in the same words with a
     * different time or reference, so they stay apart.
     */
    private fun isSecondAlert(p: Parsed, a: Alert, e: LedgerEntry): Boolean {
        val q = e.parsed
        val mine = e.alerts.filter { it.source == a.source }
        if (mine.isEmpty() || q.amountPaise != p.amountPaise || q.currency != p.currency || q.direction != p.direction) return false
        if (p.ref != null && q.ref != null && p.ref != q.ref) return false
        if (p.account == null || q.account == null || p.account.type != q.account.type || !p.account.compatibleWith(q.account)) return false
        val gap = mine.minOf { abs(it.at - a.at) }
        if (mine.any { it.text == a.text }) return gap <= if (Regex("\\d{2}:\\d{2}:\\d{2}|\\d{12}").containsMatchIn(a.text)) DAY else MIN
        if (mine.any { form(it.text) == form(a.text) }) return false
        if (sharesWord(p.counterparty, q.counterparty)) return gap <= if (p.ref == null && q.ref == null) DAY * 3 / 2 else 10 * MIN
        // Other words, same card and amount, minutes apart: the two alerts just name the shop differently.
        return gap <= 10 * MIN
    }

    /** The opening words of an alert, which tell one wording from another. */
    private fun form(t: String) = t.filter(Char::isLetter).lowercase().take(12)

    /** Wallet apps often do not say which bank paid, so they match any account. */
    private fun accountsAgree(a: Account?, b: Account?): Boolean =
        a == null || b == null || a.type == AccountType.WALLET || b.type == AccountType.WALLET || a.compatibleWith(b)

    private fun window(s: Source, others: Set<Source>, p: Parsed, q: Parsed): Long {
        // Email can lag by hours, but then the names must agree.
        val email = s == Source.EMAIL || Source.EMAIL in others
        return if (email && sharesWord(p.counterparty, q.counterparty)) 12 * 60 * MIN else 20 * MIN
    }

    private fun sharesWord(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        fun words(s: String) = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toSet()
        return words(a).any { it in words(b) }
    }

    /** Keeps the most detailed value of each field. */
    fun merge(old: Parsed, new: Parsed): Parsed = old.copy(
        account = betterAccount(old.account, new.account),
        counterparty = betterName(old, new),
        // The full UPI ID beats one with most of it hidden.
        vpa = listOfNotNull(old.vpa, new.vpa).let { l -> l.firstOrNull { !it.startsWith("*") } ?: l.firstOrNull() },
        ref = old.ref ?: new.ref,
        kind = if (old.kind == Kind.NORMAL) new.kind else old.kind,
        viaUpi = old.viaUpi || new.viaUpi,
        time = minOf(old.time, new.time),
    )

    /** A name the bank printed beats one guessed from the UPI ID. */
    private fun betterName(old: Parsed, new: Parsed): String? {
        val guessed = old.counterparty == null || old.vpa?.let(TextTools::nameFromVpa) == old.counterparty
        return if (guessed) new.counterparty?.takeIf { it != new.vpa?.let(TextTools::nameFromVpa) } ?: old.counterparty ?: new.counterparty else old.counterparty
    }

    /**
     * Names for payments whose UPI ID is hidden, learned from other payments with the same ending.
     * If two different people share the ending, neither name is used.
     */
    fun namesForHidden(hidden: Set<String>, known: List<Pair<String, String>>): Map<String, String> = hidden.mapNotNull { h ->
        known.filter { TextTools.sameVpa(h, it.first) }.map { it.second }.distinctBy { it.lowercase() }.singleOrNull()?.let { h to it }
    }.toMap()

    private fun betterAccount(a: Account?, b: Account?): Account? {
        fun score(x: Account?) = if (x == null) -1 else (if (x.type != AccountType.WALLET) 10 else 0) + (x.last4?.length ?: 0) + (if (x.bank == null) 0 else if (x.bank.startsWith("Scapia ")) 2 else 1)
        val best = if (score(b) > score(a)) b else a
        val other = if (best === a) b else a
        // "RuPay Credit Card" said by any channel beats a guess of plain bank account.
        val credit = other != null && best != null && other.type == AccountType.CREDIT_CARD && best.last4 == null
        return if (credit) best.copy(type = AccountType.CREDIT_CARD) else best
    }

    /** "to a/c **9988", where 9988 is another account of the user. */
    fun toOwnAccount(p: Parsed, ownLast4: Set<String>): Boolean =
        p.direction == Direction.OUT && Regex("^Account (\\d{3,4})$").find(p.counterparty.orEmpty())?.groupValues?.get(1)?.let { n -> ownLast4.any { it.endsWith(n) } } == true

    /**
     * Finds the other leg of money moving between the user's own accounts, or a card bill payment.
     * Returns the entry and the kind both legs should get, so neither counts as spending or income.
     */
    fun findOtherLeg(p: Parsed, recent: List<LedgerEntry>): Pair<LedgerEntry, Kind>? {
        if (p.currency != "INR") return null
        val opposite = recent.filter {
            it.parsed.direction != p.direction && it.parsed.amountPaise == p.amountPaise && it.parsed.currency == "INR" &&
                it.parsed.kind != Kind.REFUND && it.parsed.kind != Kind.CASH_WITHDRAWAL && it.parsed.kind != Kind.FOR_OTHERS && it.parsed.kind != Kind.RETURNED
        }
        if (p.kind == Kind.REFUND || p.kind == Kind.CASH_WITHDRAWAL) return null
        // Both sides of one UPI transfer carry the same reference number.
        if (p.ref != null) opposite.firstOrNull { it.parsed.ref == p.ref }?.let { return it to Kind.SELF_TRANSFER }

        // Money put on a FASTag: the tolls it pays are the spending.
        val topUp = { q: Parsed -> q.direction == Direction.IN && q.kind == Kind.SELF_TRANSFER && q.account?.type == AccountType.WALLET }
        opposite.filter { (topUp(p) || topUp(it.parsed)) && abs(it.parsed.time - p.time) <= DAY / 2 }
            .minByOrNull { abs(it.parsed.time - p.time) }?.let { return it to Kind.SELF_TRANSFER }

        val billIn = { q: Parsed -> q.direction == Direction.IN && q.kind == Kind.CARD_BILL }
        val bankOut = { q: Parsed -> q.direction == Direction.OUT && q.account?.type != AccountType.CREDIT_CARD }
        return opposite.filter { (billIn(p) && bankOut(it.parsed)) || (billIn(it.parsed) && bankOut(p)) }
            .filter { abs(it.parsed.time - p.time) <= 3 * DAY }
            // A small bill that equals a shop payment is a coincidence, not a bill payment. Require no merchant match.
            .filter { val o = if (p.direction == Direction.OUT) p else it.parsed; o.kind == Kind.CARD_BILL || Categorizer.byKeyword(o.counterparty, o.vpa) == null }
            .minByOrNull { abs(it.parsed.time - p.time) }?.let { it to Kind.CARD_BILL }
    }
}
