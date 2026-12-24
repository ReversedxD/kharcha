package app.kharcha.core

import java.time.*

/** Checking tool: runs Habits and Places over real payments. Input rows: id, time, amount, currency, direction, kind, category, name, vpa. Prints shares and counts, never names or amounts. */
object HabitCount {
    @JvmStatic fun main(a: Array<String>) {
        val today = LocalDate.now(ZoneId.of("Asia/Kolkata"))
        val all = generateSequence(::readLine).map { it.split('\t') }.map { r ->
            Entry(r[0].toLong(), Parsed(r[2].toLong(), r[3], Direction.valueOf(r[4]), Kind.valueOf(r[5]), null, r[7].ifEmpty { null }, r[8].ifEmpty { null }, null, r[1].toLong(), false), r[6], "", setOf(Source.SMS))
        }.toList()
        val t0 = System.nanoTime(); val p = Patterns.of(all, today); val h = Habits.of(p, today); val fresh = Places.newLately(p, today)
        println("payments ${all.size}, worked out in ${(System.nanoTime() - t0) / 1_000_000} ms")
        if (h == null) { println("no habits"); return }
        val used = h.cells.flatten().flatMap { it.entries }
        println("everyday payments used ${used.size}, each once: ${used.map { it.id }.toSet().size == used.size}, empty squares ${h.cells.flatten().count { it.entries.isEmpty() }}")
        println("days against average: " + h.days.joinToString { "%.2f".format(it.toDouble() / h.average) } + " | biggest square: ${h.biggest.day} ${h.biggest.part}")
        h.notes.forEach { println("note ${it.kind} ${it.day ?: ""} money ${it.money}% count ${it.count}% entries ${it.entries.size} mostly ${it.mostly}") }
        println("IDS " + used.joinToString(",") { "${it.id}" })
        println("places ${p.regulars.size}: visits by money ${p.regulars.take(8).map { it.entries.size }}, by visits ${p.regulars.map { it.entries.size }.sortedDescending().take(8)}, new lately ${fresh.map { it.entries.size }}")
        println("new places first paid days ago: ${fresh.map { java.time.temporal.ChronoUnit.DAYS.between(Habits.day(it.entries.first()), today) }}")
    }
}
