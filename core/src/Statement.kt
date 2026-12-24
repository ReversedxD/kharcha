package app.kharcha.core

import java.time.*

/** Reads the bill out of a card statement's text. Layouts differ by bank, so it works from the labels, not from positions. */
object StatementReader {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val money = Regex("(?:₹|\\bRs\\.?|\\bINR|`)?\\s*(-?\\d[\\d,]*\\.\\d{2})\\s*(CR|Cr|cr|C|DR|Dr|D)?(?![\\d%])")
    private val dates = Regex("(?<![\\d.,])(\\d{1,2})[-/. ](\\d{1,2}|[A-Za-z]{3,9})[-/., ]+(\\d{4}|\\d{2})\\b|([A-Za-z]{3,9}) (\\d{1,2}),? (\\d{4})")
    private val total = Regex("(?i)total (?:amount |payment |amt\\.? )?(?:due|dues|outstanding|payable)|(?:total|closing) balance|amount payable")
    private val least = Regex("(?i)min(?:imum)?\\.? (?:amount |payment |amt\\.? )?(?:due|payable)")
    private val dueLabel = Regex("(?i)(?:payment )?due date|pay(?:ment)? by|payable by|due (?:on|by)|remember to pay by")

    private val rule = Regex("(?i)\\b(first|last|letters?|digits?|characters?|alphabets?|date of birth|birth|DOB|DDMM\\w*|upper ?case|lower ?case|capitals?|small case|customer id|customer number|CRN|PAN)\\b")
    private val warning = Regex("(?i)never|do not|don't|does not|not share|net ?banking|\\bOTP\\b|user id|\\bCVV\\b")

    /** The bank's own words on how it makes the password. Null when the email's text does not say, for instance because it is in a picture. */
    fun passwordHint(email: String): String? {
        val l = TextTools.clean(email).lines()
        fun score(from: Int, to: Int) = l.subList(from.coerceAtLeast(0), to.coerceAtMost(l.size)).filter { !warning.containsMatchIn(it) }.flatMap { x -> rule.findAll(x).map { it.value.lowercase() } }.distinct().size
        val at = l.indices.filter { Regex("(?i)password").containsMatchIn(l[it]) && !(warning.containsMatchIn(l[it]) && l[it].length < 220) }
        // The rule itself, or being told to look it up in an app.
        val best = at.maxByOrNull { score(it - 1, it + 6) }?.takeIf { score(it - 1, it + 6) >= 2 }
            ?: at.firstOrNull { Regex("(?i)\\b(?:app|view|find|open|see|get|know)\\b").containsMatchIn(l[it]) || Regex("(?i)\\bapp\\b").containsMatchIn(l.subList(it, minOf(l.size, it + 4)).joinToString(" ")) } ?: return null
        // The bank may give several ways, and the example can come between them: start at the first line that states a rule.
        val start = (maxOf(0, best - 10)..best).firstOrNull { score(it, it + 1) >= 2 }?.let { r -> if (r > 0 && r - 1 in at) r - 1 else r } ?: best
        val near = l.subList(start, minOf(l.size, start + 18)).filterNot { warning.containsMatchIn(it) && it.length < 220 }
        // Stop after the last line about the password, plus its example when that is on the line below.
        val end = near.indexOfLast { rule.containsMatchIn(it) || Regex("(?i)password").containsMatchIn(it) }
        val lines = if (score(best - 1, best + 6) >= 2) near.take(end + if (near.getOrNull(end)?.trim(' ', ':', '-').equals("password", true)) 2 else 1) else near.take(4)
        val out = StringBuilder()
        for (x in lines) {
            if (out.isNotEmpty() && out.length + x.length > 700) break
            if (out.isNotEmpty()) out.append('\n')
            out.append(x)
        }
        // One very long paragraph: keep the sentences around the rule.
        if (out.length > 800) {
            val hit = Regex("(?i)password").findAll(out).map { it.range.first }.maxByOrNull { h -> rule.findAll(out.substring(h, minOf(out.length, h + 260))).count() } ?: 0
            val from = out.lastIndexOf(". ", hit).let { if (it < 0) 0 else it + 2 }
            val cut = out.substring(from, minOf(out.length, from + 420))
            return cut.substring(0, cut.lastIndexOfAny(charArrayOf('.', ' ')).coerceAtLeast(1)).trim()
        }
        return out.toString()
    }

    /**
     * Which card a statement is for: the one of the owner's cards whose number it shows, else the number it prints.
     * Null when that isn't clear, because a bill saved against the wrong card is worse than none.
     */
    fun card(text: String, mail: String, known: List<String>): String? {
        fun shown(t: String) = Regex("(?i)(?:[X*•]{2,}|\\d{4})[X*• -]*[X*•]{2,}[ -]*(\\d{4})\\b|(?:[X*•]{2,}|ending(?: with| in)?)[ -]*(\\d{4})\\b").findAll(t).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.distinct().toList()
        // Some print it spaced out: "X X X X  1 2 3 4".
        fun tight(t: String) = Regex("(?<![\\w*])[Xx*\\d](?: +[Xx*\\d](?![\\w*])){7,}").replace(t) { it.value.replace(" ", "") }
        val inFile = shown(tight(text)); val all = inFile + shown(mail)
        val mine = known.filter { it in all }
        return when {
            mine.size == 1 -> mine[0]
            mine.size > 1 -> null
            inFile.size == 1 -> inFile[0]
            inFile.isEmpty() -> known.singleOrNull()
            else -> null
        }
    }

    /** Some months nothing is owed, and the statement gives no due date. */
    fun nothingToPay(text: String) = Regex("(?i)no payment (?:is )?(?:required|due)").containsMatchIn(text)

    fun read(text: String, bank: String, last4: String?, sentAt: Long, zone: ZoneId = ZoneId.of("Asia/Kolkata")): Bill? {
        val lines = text.replace('\u00A0', ' ').lines().map { it.trim().replace(Regex("[ \\t]+"), " ") }.filter { it.isNotEmpty() }
        val sent = Instant.ofEpochMilli(sentAt).atZone(zone).toLocalDate()
        val sum = value(lines, total) ?: return null
        val min = value(lines, least)
        // The due date is the one next to its label; failing that, the only date in the weeks after the statement.
        val due = near(lines, dueLabel, sent) ?: lines.take(80).flatMap { days(it) }.filter { it.isAfter(sent.plusDays(8)) && it.isBefore(sent.plusDays(35)) }.distinct().singleOrNull() ?: return null
        if (min != null && sum > 0 && min > sum) return null
        return Bill(Account(bank, last4, AccountType.CREDIT_CARD), sum, min, due, sentAt)
    }

    /** The amount for a label: on the same line, or below it. In a table the labels come first and the figures follow in the same order. */
    private fun value(lines: List<String>, label: Regex): Long? {
        for ((i, l) in lines.withIndex()) {
            val at = label.find(l) ?: continue
            money.find(l, at.range.last + 1)?.let { return paise(it) }
            if (money.containsMatchIn(l)) continue
            // How many amount columns stand before this one.
            val before = Regex("(?i)min(?:imum)? (?:amount |payment )?due|total (?:amount |payment )?dues?|(?:available |total )?credit limit|cash limit|previous balance|opening balance|payments? ?(?:received|/|&|and) ?(?:other )?(?:credits?)?|purchases?|finance charges").findAll(l.substring(0, at.range.first)).count()
            val next = lines.drop(i + 1).take(4).firstOrNull { money.containsMatchIn(it) } ?: continue
            // HDFC prints a sum, "previous received + purchases + charges = total". The total is what follows the equals sign.
            if (label === total && '=' in next) money.find(next, next.lastIndexOf('='))?.let { return paise(it) }
            val m = money.findAll(next).toList()
            return paise(m.getOrNull(before) ?: m.first())
        }
        return null
    }

    private fun near(lines: List<String>, label: Regex, sent: LocalDate): LocalDate? {
        fun ok(d: LocalDate) = d.isAfter(sent.minusDays(3)) && d.isBefore(sent.plusDays(45))
        for ((i, l) in lines.withIndex()) {
            val at = label.find(l) ?: continue
            days(l.substring(at.range.last + 1)).firstOrNull(::ok)?.let { return it }
            // Rows may also hold the billing period and the statement's own date. The due date is the latest of them.
            lines.drop(i + 1).take(3).flatMap(::days).filter(::ok).maxOrNull()?.let { return it }
            // "Due on 5 Jan", with the year left out.
            Regex("^\\W*(\\d{1,2})(?:st|nd|rd|th)? ([A-Za-z]{3,9})\\b").find(l.substring(at.range.last + 1))?.let { m ->
                val month = months.indexOf(m.groupValues[2].lowercase().take(3)) + 1
                (sent.year..sent.year + 1).mapNotNull { y -> runCatching { LocalDate.of(y, month, m.groupValues[1].toInt()) }.getOrNull() }.firstOrNull(::ok)?.let { return it }
            }
        }
        return null
    }

    private fun days(l: String): List<LocalDate> = dates.findAll(l).mapNotNull { m ->
        val g = m.groupValues
        val (d, mo, y) = if (g[1].isNotEmpty()) Triple(g[1], g[2], g[3]) else Triple(g[5], g[4], g[6])
        val month = mo.toIntOrNull() ?: (months.indexOf(mo.lowercase().take(3)) + 1)
        runCatching { LocalDate.of(y.toInt().let { if (it < 100) 2000 + it else it }, month, d.toInt()) }.getOrNull()
    }.toList()

    private fun paise(m: MatchResult): Long {
        val v = m.groupValues[1].replace(",", "").toBigDecimal().movePointRight(2).toLong()
        return if (m.groupValues[2].startsWith("c", true)) -v else v
    }
}
