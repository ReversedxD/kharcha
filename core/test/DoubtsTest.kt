package app.kharcha.core

import kotlin.test.*

class DoubtsTest {
    private var n = 0L
    private fun e(rs: Long, name: String?, h: Int, dir: Direction = Direction.OUT, kind: Kind = Kind.NORMAL, cat: String = Categories.UPI) =
        Entry(++n, Parsed(rs * 100, "INR", dir, kind, Account("HDFC Bank", "1234", AccountType.BANK), name, null, null, at(h, 0), true), cat, "", setOf(Source.SMS))

    @Test fun asksOnlyAboutWhatIsUnclear() {
        val all = listOf(
            e(25_000, "Ravi", 1), e(300, "Ravi", 5), e(30_000, "Landlord", 2, cat = "Rent & home"), e(500, "Tea", 3),
            e(12_000, "Neha", 4, Direction.IN, cat = "From people"), e(50_000, "Acme", 4, Direction.IN, cat = "Salary"),
            e(40, "Metro", 6), e(40, "Metro", 6), e(40, "Metro", 9),
            e(9_000, "Cred", 7, kind = Kind.CARD_BILL), e(9_000, null, 8, Direction.IN, Kind.CARD_BILL), e(7_000, null, 8, Direction.IN, Kind.CARD_BILL),
        )
        val d = Doubts.of(all, emptySet())
        assertEquals(listOf(1L, 2L), (d[0] as Doubt.Big).entries.map { it.id })
        assertEquals("Neha", (d[1] as Doubt.Sender).entries.single().parsed.counterparty)
        assertEquals(listOf(7L, 8L), (d[2] as Doubt.Twice).entries.map { it.id })
        assertEquals(12L, (d[3] as Doubt.Bill).entries.single().id)
        assertEquals(4, d.size)
        assertEquals(3, Doubts.of(all, setOf(d[0].id)).size)
    }
}
