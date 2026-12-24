package app.kharcha.core

enum class Source { SMS, EMAIL, APP, MANUAL }
enum class Direction { OUT, IN }

/** Only NORMAL, CASH_WITHDRAWAL and REFUND affect the totals. */
enum class Kind {
    NORMAL, REFUND, CASH_WITHDRAWAL, CARD_BILL, SELF_TRANSFER,
    /** Paid for someone else, or their money coming back. */
    FOR_OTHERS,
    /** Money that came back without having been spent, such as an IPO application that got no shares. */
    RETURNED;

    val counted: Boolean get() = this == NORMAL || this == REFUND || this == CASH_WITHDRAWAL
}

enum class AccountType { BANK, CREDIT_CARD, WALLET, CASH }

/** [last4] may hold only 3 digits: ICICI prints "XX123" in SMS. */
data class Account(val bank: String?, val last4: String?, val type: AccountType) {
    // Scapia has a Visa and a RuPay card. Some of its alerts, such as bill payments, do not say which.
    private fun sameIssuer(a: String, b: String) = (a == "Scapia" && b.startsWith("Scapia ")) || (b == "Scapia" && a.startsWith("Scapia "))

    /** False only when the two clearly cannot be the same account. */
    fun compatibleWith(o: Account): Boolean {
        if (bank != null && o.bank != null && bank != o.bank && !sameIssuer(bank, o.bank)) return false
        if (last4 != null && o.last4 != null && !last4.endsWith(o.last4) && !o.last4.endsWith(last4)) return false
        return true
    }
}

/** One SMS, email or app notification, before we know whether it is about money. */
data class RawMessage(
    val source: Source,
    /** SMS header, email address, or app package name. */
    val sender: String,
    val title: String,
    val body: String,
    val receivedAt: Long,
)

data class Parsed(
    val amountPaise: Long,
    val currency: String,
    val direction: Direction,
    val kind: Kind,
    val account: Account?,
    val counterparty: String?,
    val vpa: String?,
    val ref: String?,
    val time: Long,
    val viaUpi: Boolean,
)

sealed interface ParseResult {
    data class Txn(val parsed: Parsed) : ParseResult
    /** Looks like money moved, but we could not read it. Shown to the user, never dropped. */
    data class Unclear(val reason: String) : ParseResult
    data class Ignored(val reason: String) : ParseResult
}
