package app.kharcha.core

import java.time.*

/** One charge a card statement lists that the bank never sent an alert for. Negative when the bank gave it back. */
data class Charge(val name: String, val paise: Long, val day: LocalDate?, val line: String)

/** All charges of one kind on one statement, recorded as a single payment with its lines as the proof. */
data class ChargeGroup(val name: String, val paise: Long, val back: Boolean, val day: LocalDate?, val lines: List<String>)

/**
 * Reads fees, interest and tax from a card statement. Deliberately narrow: a line counts only when it is dated like a transaction
 * and uses the bank's own wording, so shops with "fee" in their name and the worked examples in the small print are left out.
 * The principal of an EMI is left out too, because the purchase itself is already recorded.
 */
object ChargeReader {
    /** Banks whose real statements this has been checked against. */
    val banks = setOf("HDFC Bank", "ICICI Bank", "SBI Card", "Slice")

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val dated = Regex("^\\W*(\\d{1,2})(?:[-/](\\d{1,2})[-/](\\d{4})| ([A-Za-z]{3}) '?(\\d{2,4}))\\b")
    private val amount = Regex("(\\d[\\d,]*\\.\\d{2})(?!\\d|\\s*%)")
    private val tax = Regex("(?i)^\\W*[ICS]GST (CR|DB) @")
    private fun r(s: String) = Regex("(?i)$s")
    private val kinds = listOf(
        r("\\b[ICS]GST[- ]") to "GST on card charges",
        r("\\bEMI, ?INT\\b|\\binterest amount amorti[sz]ation") to "EMI interest",
        r("\\bEMI, ?PROC\\w* ?FEE|\\bEMI processing fee") to "EMI processing fee",
        r("\\bon all DCC transaction|\\bFCY MARKUP FEE|\\bforeign currency (?:markup|transaction) fee") to "Foreign currency fee",
        r("\\b(?:cashback|rewards?) redemption fee") to "Cashback redemption fee",
        r("\\b(?:annual|joining) fee\\b") to "Card annual fee",
        r("\\blate (?:payment )?(?:fee|charge)s?\\b") to "Late payment fee",
        r("\\bover ?limit (?:fee|charge)s?\\b") to "Over limit fee",
        r("\\bcash advance (?:fee|charge)s?\\b") to "Cash advance fee",
        r("\\b(?:finance|interest) charges?\\b") to "Card interest",
    )

    fun read(text: String, bank: String): List<Charge> {
        val lines = text.replace('\u00A0', ' ').lines().map { it.trim().replace(Regex("[ \\t]+"), " ") }
        if (bank == "Slice") return slice(lines)
        var last: LocalDate? = null
        return lines.mapNotNull { l ->
            val isTax = tax.containsMatchIn(l)
            val at = dated.find(l)
            if (at == null && !isTax) return@mapNotNull null
            val name = kinds.firstOrNull { it.first.containsMatchIn(l) }?.second ?: return@mapNotNull null
            val m = amount.findAll(l).lastOrNull() ?: return@mapNotNull null
            val paise = m.groupValues[1].replace(",", "").toBigDecimal().movePointRight(2).toLong()
            if (paise == 0L) return@mapNotNull null
            val after = l.substring(m.range.last + 1).trim(); val before = l.substring(0, m.range.first)
            val credit = tax.find(l)?.groupValues?.get(1).equals("CR", true) || Regex("(?i)^cr?\\b").containsMatchIn(after) || Regex("\\+ ?[C₹]? ?$").containsMatchIn(before)
            // Tax lines without a date belong to the fee just above them.
            Charge(name, if (credit) -paise else paise, at?.let(::day)?.also { last = it } ?: last, l)
        }
    }

    /** slice has no lines for charges, only totals in its summary. */
    private fun slice(lines: List<String>): List<Charge> {
        val from = lines.indexOfFirst { it.contains("statement summary", true) }
        if (from < 0) return emptyList()
        return lines.drop(from + 1).takeWhile { !it.contains("total amount due", true) }.mapNotNull { l ->
            val name = when { l.startsWith("Interest", true) -> "Card interest"; l.startsWith("Surcharge", true) -> "Card surcharge"; Regex("(?i)^(late|fee|charge)").containsMatchIn(l) -> "Late payment fee".takeIf { l.startsWith("late", true) } ?: "Card fees"; else -> return@mapNotNull null }
            val paise = Regex("\\d[\\d,]*(?:\\.\\d{1,2})?").find(l)?.value?.replace(",", "")?.toBigDecimal()?.movePointRight(2)?.toLong() ?: return@mapNotNull null
            if (paise == 0L) null else Charge(name, paise, null, l)
        }
    }

    fun group(l: List<Charge>): List<ChargeGroup> = l.groupBy { it.name to (it.paise < 0) }.map { (k, v) ->
        ChargeGroup(k.first, v.sumOf { kotlin.math.abs(it.paise) }, k.second, v.mapNotNull { it.day }.maxOrNull(), v.map { it.line })
    }

    private fun day(m: MatchResult): LocalDate? {
        val g = m.groupValues
        val month = g[2].toIntOrNull() ?: (months.indexOf(g[4].lowercase()) + 1)
        val year = (g[3].ifEmpty { g[5] }).toIntOrNull()?.let { if (it < 100) 2000 + it else it } ?: return null
        return runCatching { LocalDate.of(year, month, g[1].toInt()) }.getOrNull()
    }
}
