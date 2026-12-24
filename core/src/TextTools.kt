package app.kharcha.core

object TextTools {
    private val entities = mapOf(
        "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "rsquo" to "'", "lsquo" to "'",
        "ndash" to "-", "mdash" to "-", "zwnj" to "", "zwj" to "", "shy" to "",
    )

    /** Small HTML to text conversion, enough for bank alert emails. */
    fun htmlToText(html: String): String {
        var s = html
        s = s.replace(Regex("(?is)<!--.*?-->"), " ")
        s = s.replace(Regex("(?is)<(style|script|head|title)\\b.*?</\\1\\s*>"), " ")
        s = s.replace(Regex("(?i)<(br|/p|/div|/tr|/li|/h[1-6]|/table)\\b[^>]*>"), "\n")
        s = s.replace(Regex("(?i)</t[dh]\\s*>"), " ")
        s = s.replace(Regex("(?s)<[^>]{0,5000}>"), "")
        s = Regex("&(#x?[0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});").replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x", true) -> codePoint(e.drop(2).toIntOrNull(16))
                e.startsWith("#") -> codePoint(e.drop(1).toIntOrNull())
                else -> entities[e.lowercase()] ?: m.value
            }
        }
        return clean(s)
    }

    private fun codePoint(cp: Int?): String =
        if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else " "

    /** Tidies spaces but keeps line breaks, because Axis and HDFC put meaning in lines. */
    fun clean(s: String): String = s
        .replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF\\u00AD]"), "")
        .replace('\u00A0', ' ').replace('\u202F', ' ').replace("\r", "\n")
        .lines().map { it.trim().replace(Regex("[ \\t]+"), " ") }.filter { it.isNotEmpty() }.joinToString("\n")

    fun prettyName(raw: String): String? {
        var s = raw.replace('\n', ' ').trim()
        s = s.replace(Regex("(?i)^(paytm|raz|rzp|pyu|payu|ccavenue|bil|ind|upi|www)[*./]+\\s*"), "")
        s = s.replace(Regex("(?i)^(m/s|mr|mrs|ms|shri|smt)\\.?\\s+"), "")
        s = s.replace(Regex("[*_+]+"), " ").replace(Regex("\\s+"), " ").trim(' ', '.', ',', ';', ':', '-', '/', '(', ')', '\'', '"', '!')
        if (s.length < 2 || s.none { it.isLetter() }) return null
        if (s == s.uppercase() || s == s.lowercase()) {
            s = s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        }
        return s.take(60)
    }

    /** A guess from a full UPI ID, such as "ravi.kumar@okaxis". A hidden one ("*umar@okaxis") says too little to guess. */
    fun nameFromVpa(v: String): String? {
        if (v.startsWith("*")) return null
        val user = v.substringBefore('@')
        if (user.startsWith("paytmqr") || Regex("^(q\\d{6,}|bharatpe.*|gpay-?\\d+|paytm\\.s.*|vyapar.*)$").matches(user)) return null
        if (user.count { it.isDigit() } >= 5) return null
        return prettyName(user.replace(Regex("[._-]+"), " ").replace(Regex("\\d+$"), ""))
    }

    /** True when both can be the same UPI ID, one of them possibly hidden. */
    fun sameVpa(a: String, b: String): Boolean = when {
        a == b -> true
        a.startsWith("*") && !b.startsWith("*") -> b.endsWith(a.drop(1))
        b.startsWith("*") && !a.startsWith("*") -> a.endsWith(b.drop(1))
        else -> false
    }

    private val notWord = Regex("[^a-z0-9]+")
    private val longNumber = Regex("\\d{9,}")
    private val phone = Regex("^(\\+?91)?[6-9]\\d{9}(-\\d)?@")

    /** Stable key for remembering what the user called a merchant. */
    fun merchantKey(vpa: String?, name: String?): String? {
        // Payment gateways hand out a new VPA per bill, so for those the name is the stable part.
        val n = name?.lowercase()?.replace(notWord, " ")?.trim()?.takeIf { it.isNotEmpty() }
        val v = vpa?.lowercase()
        val perBill = v != null && longNumber.containsMatchIn(v.substringBefore('@')) && !phone.containsMatchIn(v)
        return when {
            n != null -> "n:$n"
            v != null && !perBill -> "v:$v"
            else -> null
        }
    }
}
