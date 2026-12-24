package app.kharcha.core

import kotlin.math.abs

/** Something the app is not sure about and only the owner can settle. */
sealed interface Doubt {
    val id: String
    val entries: List<Entry>
    /** A large payment to a person. "UPI transaction" says nothing about it. */
    data class Big(override val entries: List<Entry>) : Doubt { override val id = "big:${entries.first().key ?: entries.first().id}" }
    /** Someone who sends a lot of money. */
    data class Sender(override val entries: List<Entry>) : Doubt { override val id = "from:${entries.first().key}" }
    /** Same payee and amount within an hour: two payments, or one reported twice? */
    data class Twice(override val entries: List<Entry>) : Doubt { override val id = "twice:${entries.joinToString("-") { "${it.id}" }}" }
    /** Money out, then the same amount back in: lent, shared, or moved between own accounts? First entry is the payment. */
    data class Back(override val entries: List<Entry>) : Doubt { override val id = "back:${entries[0].id}-${entries[1].id}" }
    /** A card says its bill was paid, but no account shows the money leaving, or the other way round. */
    data class Bill(override val entries: List<Entry>) : Doubt { override val id = "bill:${entries.first().id}" }
}

object Doubts {
    private const val HOUR = 3_600_000L
    private const val BIG = 20_000_00L
    private const val SENDER = 10_000_00L

    fun of(all: List<Entry>, settled: Set<String>): List<Doubt> {
        val inr = all.filter { it.parsed.currency == "INR" }
        fun groups(l: List<Entry>) = l.groupBy { it.key ?: "#${it.id}" }.values.sortedByDescending { g -> g.sumOf { it.parsed.amountPaise } }

        val twice = ArrayList<Doubt>()
        val byWhat = inr.filter { it.counted && Source.MANUAL !in it.sources }.groupBy { Triple(it.key ?: return@groupBy null, it.parsed.amountPaise, it.parsed.direction) }
        for ((k, l) in byWhat) if (k != null) l.sortedBy { it.parsed.time }.zipWithNext { a, b -> if (b.parsed.time - a.parsed.time <= HOUR) twice += Doubt.Twice(listOf(a, b)) }

        val bills = inr.filter { it.parsed.kind == Kind.CARD_BILL }
        val odd = bills.filter { b -> bills.none { o -> o.parsed.direction != b.parsed.direction && o.parsed.amountPaise == b.parsed.amountPaise && abs(o.parsed.time - b.parsed.time) <= 96 * HOUR } }

        // The same amount going out and coming back. Each payment is paired once, closest in time first.
        val outs = inr.filter { it.parsed.kind == Kind.NORMAL && it.parsed.direction == Direction.OUT }.groupBy { it.parsed.amountPaise }
        val used = HashSet<Long>()
        val back = inr.filter { it.parsed.kind == Kind.NORMAL && it.parsed.direction == Direction.IN }.sortedBy { it.parsed.time }.mapNotNull { b ->
            outs[b.parsed.amountPaise].orEmpty().filter { o ->
                val gap = abs(o.parsed.time - b.parsed.time)
                o.id !in used && (o.key != null && o.key == b.key && gap <= 720 * HOUR || b.parsed.amountPaise >= 2000_00L && gap <= 72 * HOUR || o.parsed.account?.bank != b.parsed.account?.bank && b.parsed.amountPaise >= 500_00L && gap <= HOUR)
            }.minByOrNull { abs(it.parsed.time - b.parsed.time) }?.let { o -> used += o.id; Doubt.Back(listOf(o, b)) }
        }

        // A payee counts as big through one large payment; its smaller ones come along.
        val out = groups(inr.filter { it.counted && it.parsed.direction == Direction.OUT && it.category in Categories.automatic }).filter { g -> g.any { it.parsed.amountPaise >= BIG } }
        val senders = groups(inr.filter { it.counted && it.parsed.direction == Direction.IN && it.category in Categories.automatic }).filter { g -> g.sumOf { it.parsed.amountPaise } >= SENDER }

        return (out.map { Doubt.Big(it) } + senders.map { Doubt.Sender(it) } + back.sortedByDescending { it.entries.first().parsed.amountPaise } + twice.sortedByDescending { it.entries.first().parsed.time } + odd.sortedByDescending { it.parsed.time }.map { Doubt.Bill(listOf(it)) })
            .filter { it.id !in settled }
    }
}
