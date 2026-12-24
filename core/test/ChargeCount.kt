package app.kharcha.core

import java.util.Base64

/** Checking tool: runs the charge reader over statements piped in as "bank TAB base64". Prints counts and masked lines, never amounts. */
object ChargeCount {
    @JvmStatic fun main(a: Array<String>) {
        val seen = HashMap<String, Int>(); val per = HashMap<String, MutableSet<Int>>(); var i = 0; var sums = 0; var off = 0; var noSum = 0
        generateSequence(::readLine).forEach { row ->
            val (bank, b64) = row.split('\t'); val t = String(Base64.getDecoder().decode(b64)); i++
            val l = ChargeReader.read(t, bank)
            l.forEach { val k = "$bank | ${it.name}${if (it.paise < 0) " (given back)" else ""}"; seen.merge(k, 1, Int::plus); per.getOrPut(k) { HashSet() } += i }
            if (bank == "HDFC Bank") {
                // Its summary gives purchases and finance charges. All dated debit lines together must equal them.
                val m = Regex("\\d[\\d,]*\\.\\d{2}")
                val sum = t.lines().firstOrNull { '=' in it && '+' in it && m.findAll(it).count() == 5 }
                if (sum == null) noSum++ else {
                    fun v(s: String) = s.replace(",", "").replace(".", "").toLong()
                    val n = m.findAll(sum).map { v(it.value) }.toList()
                    val debits = t.lines().filter { Regex("^\\s*\\d{2}/\\d{2}/\\d{4}\\s*\\|").containsMatchIn(it) && !Regex("\\+ +C ?[\\d,]").containsMatchIn(it) }.sumOf { x -> m.findAll(x).lastOrNull()?.let { v(it.value) } ?: 0 }
                    if (kotlin.math.abs(debits - n[2] - n[3]) <= 100) sums++ else off++
                }
            }
        }
        seen.toSortedMap().forEach { (k, v) -> println("$k: $v lines in ${per[k]!!.size} statements") }
        println("HDFC statements whose lines add up to the bank's own totals: $sums, not: $off, no summary: $noSum")
    }
}
