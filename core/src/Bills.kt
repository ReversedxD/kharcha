package app.kharcha.core

import java.time.*

/** A card bill as the bank announced it. [totalPaise] is negative when the card has money left on it. */
data class Bill(val account: Account, val totalPaise: Long, val minPaise: Long?, val due: LocalDate, val sentAt: Long,
    /** The bank said a statement is ready, but not for how much. The amount is added up from the payments. */
    val estimated: Boolean = false)

/** Reads "your statement is ready" and "your bill is due" alerts. These are not payments, so the payment reader skips them. */
object BillReader {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val NUM = "(?:rs\\.?|inr|₹)\\s*\\.?((?:dr|cr)\\.?\\s*)?([\\d,]*\\d(?:\\.\\d{1,2})?)(\\s*cr\\b)?"
    private val about = Regex("(?i)\\bstatement\\b|\\b(is|amount|amt|total|min\\.?)\\s*due\\b|\\bpayable by\\b")
    private val total = Regex("(?i)\\btotal\\b[^\\d]{0,24}?$NUM")
    private val dueAmount = Regex("(?i)$NUM (?:is due|on (?:hdfc|icici|axis|sbi))|outstanding of $NUM,? on your credit card[^\\n]{0,40}? is due|payment of $NUM for [^\\n]{0,60}? is due")
    private val minimum = Regex("(?i)\\bmin(?:imum)?\\b[^\\d]{0,24}?$NUM")
    private val dueDate = Regex("(?i)\\b(?:due by|due on|due date|pay(?:able)?[^\\n]{0,12}? by|credit card by|by)\\W{0,4}(?:(\\d{1,2})[-/](\\d{1,2})[-/](\\d{2,4})|(\\d{1,2})(?:st|nd|rd|th)?[-/ ]+([a-z]{3})[a-z]*[-/ ,']*(\\d{2,4})?)")

    fun read(m: RawMessage, zone: ZoneId = ZoneId.of("Asia/Kolkata")): Bill? {
        if (m.source != Source.SMS && m.source != Source.EMAIL) return null
        val trust = Senders.trust(m); if (!trust.trusted || trust.bank == null) return null
        val t = TextTools.clean(m.title + "\n" + m.body).take(1500)
        // HDFC emails a locked PDF and no figures.
        if (m.source == Source.EMAIL && trust.bank == "HDFC Bank" && Regex("(?i)credit card statement").containsMatchIn(t.lineSequence().first())) {
            return Bill(Account(trust.bank, null, AccountType.CREDIT_CARD), 0, null, Instant.ofEpochMilli(m.receivedAt).atZone(zone).toLocalDate().plusDays(20), m.receivedAt, estimated = true)
        }
        // Scapia also reminds people about cards from other banks, which send their own alerts.
        val scapia = trust.bank == "Scapia" || trust.bank == "Federal Bank"
        if (scapia && !t.contains("federal", true)) return null
        val plain = Regex("(?i)total amount due").containsMatchIn(t)
        if (!about.containsMatchIn(t) || !Regex("(?i)credit\\s?card|card bill").containsMatchIn(t) || !plain && Regex("(?i)\\b(OTP|payment[^\\n]{0,40} received|received (your|a) payment|pre-?approved|offer|convert)\\b").containsMatchIn(t)) return null
        val date = dueDate.findAll(t).firstNotNullOfOrNull { date(it, m.receivedAt, zone) } ?: return null
        val hit = total.find(t) ?: dueAmount.find(t) ?: return null
        val g = hit.groupValues.drop(1).chunked(3).firstOrNull { it.size == 3 && it[1].isNotEmpty() } ?: return null
        val amount = paise(g[1]) ?: return null
        val credit = g[0].startsWith("cr", true) || g[2].isNotBlank()
        val last4 = Regex("(?i)card(?:\\s+(?:no\\.?|number|ending|with))*\\s*[x*]*(\\d{4})\\b").find(t)?.groupValues?.get(1)
        val bank = if (scapia) "Scapia" else trust.bank
        return Bill(Account(bank, last4, AccountType.CREDIT_CARD), if (credit) -amount else amount, minimum.find(t)?.groupValues?.get(2)?.let(::paise), date, m.receivedAt)
    }

    private fun paise(s: String) = s.replace(",", "").toBigDecimalOrNull()?.movePointRight(2)?.toLong()

    /** Day before month, as every Indian bank writes it. A date without a year is the next one to come. */
    private fun date(r: MatchResult, sent: Long, zone: ZoneId): LocalDate? {
        val g = r.groupValues; val on = Instant.ofEpochMilli(sent).atZone(zone).toLocalDate()
        val day = (g[1] + g[4]).toIntOrNull() ?: return null
        val month = g[2].toIntOrNull() ?: (months.indexOf(g[5].lowercase()) + 1)
        val year = (g[3] + g[6]).toIntOrNull()?.let { if (it < 100) 2000 + it else it }
        val d = runCatching { LocalDate.of(year ?: on.year, month, day) }.getOrNull()?.let { if (year == null && it.isBefore(on.minusDays(60))) it.plusYears(1) else it } ?: return null
        return d.takeIf { it.isAfter(on.minusDays(40)) && it.isBefore(on.plusDays(70)) }
    }
}
