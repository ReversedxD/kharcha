package app.kharcha.core

import kotlin.math.abs

private val bal = Regex("(?i)\\b(?:avl|avbl|avail(?:able)?|clr|clear|total|net|a/?c)?\\.?\\s*bal(?:ance)?\\b[^0-9₹]{0,30}?(?:₹|rs\\.?|inr)?\\s*:?\\s*(\\d[\\d,]*\\.\\d{1,2})")
private val num = Regex("(?i)(?:₹|rs\\.?|inr)\\s*\\.?(\\d[\\d,]*(?:\\.\\d{1,2})?)")
private fun paise(s: String) = s.replace(",", "").toBigDecimal().movePointRight(2).toLong()

/** Masked: for every step between two printed balances that does not add up, which messages could explain it. */
internal fun trace(all: List<Pair<RawMessage, ParseResult>>, bank: String, mask: Mask) {
    println("\n=== TRACE $bank")
    fun p(i: Int) = (all[i].second as? ParseResult.Txn)?.parsed
    val mine = all.indices.filter { p(it)?.let { x -> x.account?.bank == bank && x.account.type == AccountType.BANK } == true }
    var last: Long? = null; var from = 0; val seen = HashSet<String>(); val run = ArrayList<Int>()
    var n = 0; var carried = 0L
    for (i in mine) {
        val x = p(i)!!
        if (x.ref != null && !seen.add(x.ref + x.direction)) continue
        run += i
        val b = bal.find(all[i].first.body)?.groupValues?.get(1)?.let(::paise) ?: continue
        last?.let { l ->
            val gap = b - l - run.sumOf { j -> p(j)!!.let { if (it.direction == Direction.IN) it.amountPaise else -it.amountPaise } }
            carried += gap
            if (abs(gap) > 1) {
                n++
                val span = all[from].first.receivedAt - 36 * 3_600_000L..all[i].first.receivedAt + 36 * 3_600_000L
                val same = run.filter { p(it)!!.amountPaise == abs(gap) }
                val other = all.indices.filter { j -> j !in run && all[j].first.receivedAt in span && num.findAll(all[j].first.body).any { m -> paise(m.groupValues[1]) == abs(gap) } }
                val pair = run.flatMap { a -> run.filter { it > a }.map { a to it } }.firstOrNull { (a, c) -> p(a)!!.amountPaise + p(c)!!.amountPaise == abs(gap) }
                println("gap $n: ${if (gap < 0) "out" else "in"}, ${run.size} payments between, ${(all[i].first.receivedAt - all[from].first.receivedAt) / 86_400_000L} days${if (abs(carried) <= 1) ", CANCELS the earlier gaps" else ""}")
                same.take(3).forEach { println("   same amount, counted: ${mask.shape(all[it].first, all[it].second).take(150)}") }
                other.take(4).forEach { println("   same amount, not counted here (${(all[it].second as? ParseResult.Ignored)?.reason ?: p(it)?.let { q -> "${q.direction} ${q.kind} ${q.account?.bank}/${q.account?.type}" }}): ${mask.shape(all[it].first, all[it].second).take(150)}") }
                if (same.isEmpty() && other.isEmpty()) println("   " + (pair?.let { "two payments add up to it: ${mask.shape(all[it.first].first, all[it.first].second).take(90)} + ${mask.shape(all[it.second].first, all[it.second].second).take(90)}" } ?: "nothing explains it"))
            }
        }
        last = b; from = i; run.clear()
    }
}

/** Pairs in one channel that look like two alerts for one payment. */
internal fun twins(all: List<Pair<RawMessage, ParseResult>>, mask: Mask) {
    println("\n=== POSSIBLE DOUBLE ALERTS (same bank, amount and direction within 10 minutes)")
    val t = all.mapNotNull { (m, r) -> (r as? ParseResult.Txn)?.let { Triple(m, r, it.parsed) } }
    val out = ArrayList<String>()
    for (i in t.indices) for (j in i + 1 until t.size) {
        val (a, ra, x) = t[i]; val (b, rb, y) = t[j]
        if (b.receivedAt - a.receivedAt > 600_000L) break
        if (x.amountPaise != y.amountPaise || x.direction != y.direction || x.account?.bank != y.account?.bank) continue
        if (x.ref != null && y.ref != null && x.ref != y.ref) continue
        val sameName = x.counterparty != null && x.counterparty == y.counterparty
        out += "${if (x.ref != null && x.ref == y.ref) "same ref" else if (sameName) "same name" else "names differ"}, ${(b.receivedAt - a.receivedAt) / 1000}s | ${mask.shape(a, ra).take(110)} || ${mask.shape(b, rb).take(110)}"
    }
    out.groupBy { it.replace(Regex(", \\d+s"), "") }.entries.sortedByDescending { it.value.size }.take(40).forEach { println("[${it.value.size}x] ${it.value.first()}") }
}
