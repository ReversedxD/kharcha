package app.kharcha.core

/** How many different accounts and cards each bank texts about. Numbers themselves are not printed. */
internal fun accounts(txns: List<Pair<RawMessage, Parsed>>) {
    println("\n=== ACCOUNTS AND CARDS SEEN")
    txns.groupBy { "${it.second.account?.bank} ${it.second.account?.type}" }.forEach { (k, v) ->
        val nums = v.mapNotNull { it.second.account?.last4 }.groupingBy { it }.eachCount()
        val recent = v.filter { it.first.receivedAt > v.maxOf { x -> x.first.receivedAt } - 60L * 86_400_000 }.mapNotNull { it.second.account?.last4 }.toSet().size
        println("  $k: ${nums.size} numbers (${nums.values.sortedDescending().joinToString("/")} alerts), ${recent} active lately, ${v.count { it.second.account?.last4 == null }} without a number")
    }
}
