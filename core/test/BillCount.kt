package app.kharcha.core

/** How many real bill texts the reader understands. Input as for Audit. Prints counts only. */
object BillCount {
    @JvmStatic fun main(a: Array<String>) {
        val input = System.`in`.readBytes().toString(Charsets.UTF_8).replace("\r\n", "\n")
        val h = Regex("(?m)^Row: \\d+ address=(.*?), date=(\\d+), body=").findAll(input).toList()
        val ms = h.mapIndexed { i, x -> RawMessage(Source.SMS, x.groupValues[1], "", input.substring(x.range.last + 1, h.getOrNull(i + 1)?.range?.first ?: input.length).trimEnd(), x.groupValues[2].toLong()) }
        val z = java.time.ZoneId.of("Asia/Kolkata"); val today = java.time.LocalDate.now(z)
        val got = ms.mapNotNull { BillReader.read(it) }
        val distinct = got.groupBy { Triple(it.account.bank, it.account.last4, it.due) }.map { it.value.minBy { b -> b.sentAt } }
        distinct.groupBy { it.account.bank to it.account.last4 }.entries.sortedBy { it.key.first }.forEachIndexed { i, (k, l) ->
            println("  ${k.first} card ${'A' + i}: ${l.size} bills, months ${l.map { it.due.monthValue }.sorted()}, latest due in ${java.time.temporal.ChronoUnit.DAYS.between(today, l.maxOf { it.due })} days, with minimum ${l.count { it.minPaise != null }}, money left ${l.count { it.totalPaise < 0 }}, minimum above total ${l.count { (it.minPaise ?: 0) > maxOf(0, it.totalPaise) }}")
        }
        val missed = ms.filter { Regex("(?i)credit\\s?card").containsMatchIn(it.body) && Regex("(?i)\\b(total|amount|min).{0,12}due|is due\\b").containsMatchIn(it.body) && BillReader.read(it) == null }
        println("bill-like texts not read: ${missed.size} " + missed.groupingBy { it.sender.uppercase().replace(Regex("^[A-Z]{2}-"), "") }.eachCount())
        val mask = Mask(ms); missed.map { mask.shape(it, ParseResult.Ignored("")).take(230) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8).forEach { println("   ${it.value}x ${it.key}") }
    }
}
