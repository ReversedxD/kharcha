package app.kharcha.core

/** Counts the doubts in a phone's data. Input (stdin): one payment per line, fields split by the unit separator. Prints no names or amounts. */
object DoubtCount {
    @JvmStatic fun main(a: Array<String>) {
        val all = System.`in`.readBytes().toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }.map { l ->
            val f = l.split('\u001f')
            Entry(f[0].toLong(), Parsed(f[1].toLong(), f[2], Direction.valueOf(f[3]), Kind.valueOf(f[4]), if (f[7].isEmpty()) null else Account(f[5].ifEmpty { null }, f[6].ifEmpty { null }, AccountType.valueOf(f[7])),
                f[8].ifEmpty { null }, f[9].ifEmpty { null }, f[10].ifEmpty { null }, f[11].toLong(), f[12] == "1"), f[13], "", f[14].split(',').map(Source::valueOf).toSet())
        }
        val d = Doubts.of(all, emptySet())
        println("payments ${all.size}, to check ${d.size}: " + d.groupingBy { it::class.simpleName }.eachCount())
        val q = LabelQueue.of(all); println("labels: ${q.payees.size} payees, ${q.small.size} small one-offs")
        val months = all.groupBy { java.time.Instant.ofEpochMilli(it.parsed.time).atZone(java.time.ZoneId.of("Asia/Kolkata")).let { z -> z.year * 100 + z.monthValue } }
        val bad = (months + (0 to all)).filter { (_, l) -> Actual.of(l).let { x -> listOf(x.out, x.into).any { s -> s.raw - s.less.sumOf { it.amount } != s.actual || s.made.sumOf { it.amount } != s.actual && s === x.into || s.less.any { it.amount < 0 } } } }
        println("Actual screen adds up in ${months.size + 1 - bad.size} of ${months.size + 1} periods" + if (bad.isEmpty()) "" else ", not in ${bad.keys}")
        Actual.of(all).let { x -> println("over the year, ${100 - x.out.actual * 100 / x.out.raw}% of money out and ${100 - x.into.actual * 100 / x.into.raw}% of money in was not real; actual spending is ${x.out.actual * 100 / x.into.actual}% of actual income"); println("  income made of " + x.into.made.map { it.name to "${it.amount * 100 / x.into.actual}%" }) }
        patternReport(all)
        val out = all.filter { it.counted && it.parsed.direction == Direction.OUT && it.parsed.currency == "INR" }; val t = out.sumOf { it.parsed.amountPaise }
        val settled = d.filterIsInstance<Doubt.Big>().flatMap { it.entries }.sumOf { it.parsed.amountPaise }
        println("'UPI transaction' is ${out.filter { it.category == Categories.UPI }.sumOf { it.parsed.amountPaise } * 100 / t}% of spending; answering the big-payment questions explains ${settled * 100 / t}%")
    }
}

/** Shape of the patterns in real data: counts and shares, no names or amounts. */
internal fun patternReport(all: List<Entry>) {
    val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")); val t0 = System.nanoTime()
    val p = Patterns.of(all, today); val ms = (System.nanoTime() - t0) / 1_000_000
    fun s(l: List<Entry>) = l.filter { it.parsed.currency == "INR" }.sumOf { it.parsed.amountPaise }
    val parts = mapOf("repeating" to (p.repeating + p.stopped).flatMap { it.entries }, "regulars" to p.regulars.flatMap { it.entries }, "one-offs" to p.oneOffs, "rest" to p.rest); val t = parts.values.sumOf { s(it) }
    println("PATTERNS in $ms ms: " + parts.map { (k, l) -> "$k ${l.size} payments ${s(l) * 100 / t}%" }.joinToString())
    fun d(r: Patterns.Repeat) = "${r.every.word}/${if (r.fixed) "fixed" else "varies"} n=${r.entries.size} ${r.last.category} due in ${java.time.temporal.ChronoUnit.DAYS.between(today, r.next)}d${if (r.changedBy > 0) " UP" else if (r.changedBy < 0) " DOWN" else ""}${if (r.last.parsed.vpa != null || r.last.parsed.viaUpi) " upi" else ""}"
    println("repeating now ${p.repeating.size}:"); p.repeating.forEach { println("   " + d(it)) }
    println("stopped ${p.stopped.size}:"); p.stopped.forEach { println("   " + d(it)) }
    println("regulars ${p.regulars.size}, top 5 by times paid: " + p.regulars.take(5).map { "${it.entries.size}x ${it.entries.last().category}" })
    println("one-offs ${p.oneOffs.size}: " + p.oneOffs.groupingBy { it.category }.eachCount())
    println("usual month against the average month: ${p.usualMonth * 100 / maxOf(1, p.months.dropLast(1).map { it.ordinary + it.oneOff }.average().toLong())}%")
}
