package app.kharcha

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.kharcha.core.*
import kotlinx.coroutines.flow.MutableStateFlow

/** A message that looks like a payment but could not be read. */
data class Unclear(val id: Long, val sender: String, val text: String, val time: Long)

/** Everything the app knows, in one SQLite file inside the app's private storage. */
class Store(private val context: Context) : SQLiteOpenHelper(context, DB_NAME, null, 5) {

    /** Goes up on every change so that open screens reload. */
    val version = MutableStateFlow(0)
    private val parser = Parser()
    private fun changed() { version.value++ }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE txn(id INTEGER PRIMARY KEY, amount INTEGER NOT NULL, currency TEXT NOT NULL, direction TEXT NOT NULL,
               kind TEXT NOT NULL, bank TEXT, last4 TEXT, acct_type TEXT, name TEXT, vpa TEXT, ref TEXT, time INTEGER NOT NULL,
               via_upi INTEGER NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL DEFAULT '', sources TEXT NOT NULL,
               kind_locked INTEGER NOT NULL DEFAULT 0, hidden INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL("CREATE INDEX txn_time ON txn(time)")
        db.execSQL("CREATE INDEX txn_ref ON txn(ref)")
        db.execSQL("CREATE TABLE message(id INTEGER PRIMARY KEY, key TEXT UNIQUE NOT NULL, txn_id INTEGER, status TEXT NOT NULL, source TEXT, sender TEXT, text TEXT, time INTEGER)")
        db.execSQL("CREATE INDEX message_txn ON message(txn_id)")
        db.execSQL("CREATE TABLE rule(key TEXT PRIMARY KEY, name TEXT, category TEXT NOT NULL)")
        createReview(db)
        upgrade3(db)
        upgrade4(db)
        upgrade5(db)
    }

    /** Doubts the owner has settled. answer is "ok", "own", "same" (one payment seen twice) or "wrong". */
    private fun createReview(db: SQLiteDatabase) = db.execSQL("CREATE TABLE review(id TEXT PRIMARY KEY, answer TEXT NOT NULL, note TEXT, time INTEGER NOT NULL)")

    /** A rule can also say what kind of payment it is, such as a card bill. Cards and accounts can have names. */
    private fun upgrade3(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE rule ADD COLUMN kind TEXT")
        db.execSQL("CREATE TABLE account(key TEXT PRIMARY KEY, name TEXT NOT NULL)")
    }

    /** Card bills, kept with the message that announced them. */
    private fun upgrade4(db: SQLiteDatabase) = db.execSQL(
        "CREATE TABLE bill(bank TEXT NOT NULL, last4 TEXT NOT NULL, due TEXT NOT NULL, total INTEGER NOT NULL, min INTEGER, sent INTEGER NOT NULL, source TEXT NOT NULL, sender TEXT, text TEXT, estimated INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(bank, last4, due))"
    )

    private fun upgrade5(db: SQLiteDatabase) = db.execSQL("CREATE TABLE statement(id TEXT PRIMARY KEY, bank TEXT NOT NULL, sent INTEGER NOT NULL, state TEXT NOT NULL, hint TEXT, text TEXT)")

    fun statementState(id: String): String? = readableDatabase.rawQuery("SELECT state FROM statement WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getString(0) else null }

    fun saveStatement(id: String, bank: String, sent: Long, state: String, hint: String?, text: String?) {
        writableDatabase.insertWithOnConflict("statement", null, ContentValues().apply { put("id", id); put("bank", bank); put("sent", sent); put("state", state); put("hint", hint); put("text", text) }, SQLiteDatabase.CONFLICT_REPLACE)
        changed()
    }

    /** After a new password, the statements that failed are tried again. */
    fun retryStatements(bank: String) { writableDatabase.execSQL("UPDATE statement SET state='FOUND' WHERE state IN ('LOCKED','UNREAD') AND bank=?", arrayOf(bank)); changed() }
    /** Only the notes on which emails were read. Bills stay until a statement replaces them. */
    fun forgetStatements() { writableDatabase.delete("statement", null, null); changed() }

    /** The numbers of the owner's cards at a bank. A null means alerts for that card show no number. */
    fun creditCards(bank: String): List<String?> = accounts().map { it.first }.filter { it.bank == bank && it.type == AccountType.CREDIT_CARD }.map { it.last4 }.distinct()

    /** The bank's own statement is the last word on a bill. Replaces what alerts said about the same card's same bill. */
    @Synchronized
    fun saveStatementBill(b: Bill, sender: String, note: String) {
        val db = writableDatabase
        val near = arrayOf(b.account.bank, b.account.last4.orEmpty(), b.due.minusDays(4).toString(), b.due.plusDays(4).toString(), (b.sentAt - 12 * DAY_MS).toString(), (b.sentAt + 12 * DAY_MS).toString(), creditCards(b.account.bank.orEmpty()).size.toString(), b.sentAt.toString())
        db.delete("bill", "bank=?1 AND (last4=?2 OR last4='' AND CAST(?7 AS INTEGER)<2) AND (due BETWEEN ?3 AND ?4 OR sent=CAST(?8 AS INTEGER) OR estimated=1 AND sent BETWEEN CAST(?5 AS INTEGER) AND CAST(?6 AS INTEGER))", near)
        // The guess that was made from this very email.
        db.delete("bill", "bank=?1 AND estimated=1 AND ABS(sent-CAST(?2 AS INTEGER))<3600000", arrayOf(b.account.bank, b.sentAt.toString()))
        db.insertWithOnConflict("bill", null, ContentValues().apply {
            put("bank", b.account.bank); put("last4", b.account.last4.orEmpty()); put("due", b.due.toString()); put("total", b.totalPaise); put("min", b.minPaise)
            put("sent", b.sentAt); put("source", Source.EMAIL.name); put("sender", sender); put("text", note); put("estimated", 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        changed()
    }

    /**
     * Fees, interest and tax from a statement, one payment per kind, with the statement's own lines as the source.
     * Safe to call again for the same statement. Leaves out what an alert already recorded, and anything from before the records begin.
     */
    @Synchronized
    fun saveCharges(statement: String, b: Account, sentAt: Long, sender: String, charges: List<Charge>) {
        val db = writableDatabase; val zone = java.time.ZoneId.systemDefault()
        fun at(d: java.time.LocalDate?) = d?.atTime(12, 0)?.atZone(zone)?.toInstant()?.toEpochMilli() ?: sentAt
        val first = db.rawQuery("SELECT MIN(m.time) FROM message m WHERE m.txn_id IS NOT NULL AND m.key NOT LIKE 'stmt:%'", null).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else return }
        val fresh = charges.filter { c ->
            at(c.day) >= first && !db.rawQuery(
                "SELECT 1 FROM txn t WHERE t.bank=?1 AND t.amount=?2 AND t.category=?3 AND ABS(t.time-CAST(?4 AS INTEGER))<${4 * DAY_MS} AND NOT EXISTS(SELECT 1 FROM message m WHERE m.txn_id=t.id AND m.key LIKE 'stmt:%')",
                arrayOf(b.bank, kotlin.math.abs(c.paise).toString(), Categories.FEES, at(c.day).toString()),
            ).use { it.moveToFirst() }
        }
        var added = false
        ChargeReader.group(fresh).forEach { g ->
            val key = "stmt:$statement:${g.name}:${if (g.back) "back" else "out"}"
            if (hasSeen(key)) return@forEach
            val p = Parsed(g.paise, "INR", if (g.back) Direction.IN else Direction.OUT, if (g.back) Kind.REFUND else Kind.NORMAL, b, g.name, null, null, at(g.day), false)
            val note = g.lines.joinToString("\n") + if (g.lines.size > 1) "\nTogether ${money(g.paise)}" else ""
            db.beginTransaction()
            try {
                val id = db.insertOrThrow("txn", null, values(p).apply { put("category", Categories.FEES); put("sources", Source.EMAIL.name) })
                saveMessage(db, key, id, "TXN", RawMessage(Source.EMAIL, sender, "From the card statement", note, sentAt))
                db.setTransactionSuccessful(); added = true
            } finally { db.endTransaction() }
        }
        if (added) changed()
    }

    fun statementBanks(): List<StatementBank> = readableDatabase.rawQuery("SELECT bank, COUNT(*), SUM(state='OPENED'), SUM(state='LOCKED'), SUM(state='UNREAD'), SUM(state='FOUND'), (SELECT hint FROM statement h WHERE h.bank=s.bank AND state<>'NONE' AND hint IS NOT NULL ORDER BY sent DESC LIMIT 1) FROM statement s WHERE state<>'NONE' GROUP BY bank ORDER BY bank", null)
        .use { c -> c.map { StatementBank(c.getString(0), c.getInt(1), c.getInt(2), c.getInt(3), c.getInt(4), c.getInt(5), c.getString(6)) } }

    /** The first alert for a bill wins: later ones are reminders, and spending since the bill is counted from it. */
    private fun saveBill(m: RawMessage) {
        val b = BillReader.read(m) ?: return
        val row = writableDatabase.insertWithOnConflict("bill", null, ContentValues().apply {
            put("bank", b.account.bank); put("last4", b.account.last4.orEmpty()); put("due", b.due.toString()); put("total", b.totalPaise); put("min", b.minPaise)
            put("sent", b.sentAt); put("source", m.source.name); put("sender", m.sender); put("text", textOf(m)); put("estimated", if (b.estimated) 1 else 0)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        if (row != -1L) changed()
    }

    /** Bill emails that were read before the app knew what a bill was. */
    @Synchronized
    fun rereadBills() = readableDatabase.rawQuery("SELECT sender, text, time FROM message WHERE source='EMAIL' AND status='IGNORED' AND text IS NOT NULL ORDER BY time", null)
        .use { c -> c.map { RawMessage(Source.EMAIL, c.getString(0).orEmpty(), "", c.getString(1), c.getLong(2)) } }.forEach(::saveBill)

    fun bills(): List<Pair<Bill, Origin>> = readableDatabase.rawQuery("SELECT bank, last4, due, total, min, sent, source, sender, text, estimated FROM bill ORDER BY due", null).use { c ->
        c.map {
            Bill(Account(c.getString(0), c.getString(1).ifEmpty { null }, AccountType.CREDIT_CARD), c.getLong(3), if (c.isNull(4)) null else c.getLong(4), java.time.LocalDate.parse(c.getString(2)), c.getLong(5), c.getInt(9) == 1) to
                Origin(Source.valueOf(c.getString(6)), c.getString(7).orEmpty(), c.getLong(5), c.getString(8).orEmpty())
        }
    }

    override fun onOpen(db: SQLiteDatabase) { loadNames(db) }

    private fun loadNames(db: SQLiteDatabase) {
        Cards.names = db.rawQuery("SELECT key, name FROM account", null).use { c -> c.map { c.getString(0) to c.getString(1) } }.toMap()
    }

    /** Every card and account seen, most used first. */
    fun accounts(): List<Pair<Account, Int>> = readableDatabase.rawQuery(
        "SELECT bank, last4, acct_type, COUNT(*) n FROM txn WHERE hidden=0 AND bank IS NOT NULL AND acct_type IS NOT NULL GROUP BY 1,2,3 ORDER BY n DESC", null,
    ).use { c -> c.map { Account(c.getString(0), c.getString(1), AccountType.valueOf(c.getString(2))) to c.getInt(3) } }

    @Synchronized
    fun nameAccount(a: Account, name: String) {
        val db = writableDatabase
        if (name.isBlank()) db.delete("account", "key=?", arrayOf(Cards.key(a)))
        else db.insertWithOnConflict("account", null, ContentValues().apply { put("key", Cards.key(a)); put("name", name.trim()) }, SQLiteDatabase.CONFLICT_REPLACE)
        loadNames(db); changed()
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            createReview(db)
            for (t in listOf("txn", "rule")) db.execSQL("UPDATE $t SET category='Family' WHERE category='Family & friends'")
        }
        if (old < 3) upgrade3(db)
        if (old < 4) upgrade4(db)
        if (old < 5) upgrade5(db)
    }

    // ---------- incoming messages ----------

    fun hasSeen(key: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM message WHERE key=?", arrayOf(key)).use { it.moveToFirst() }

    /** [key] identifies the message, so reading the same SMS or email twice has no effect. */
    @Synchronized
    fun ingest(m: RawMessage, key: String, rememberIgnored: Boolean = false) {
        if (hasSeen(key)) return
        val db = writableDatabase
        when (val r = parser.parse(m)) {
            is ParseResult.Ignored -> { saveBill(m); if (rememberIgnored) saveMessage(db, key, null, "IGNORED", m.takeIf { BuildConfig.KEEP_SKIPPED }) }
            is ParseResult.Unclear -> { saveMessage(db, key, null, "UNCLEAR", m); changed() }
            is ParseResult.Txn -> {
                db.beginTransaction()
                try {
                    saveMessage(db, key, addParsed(db, r.parsed, m), "TXN", m)
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                changed()
            }
        }
    }

    private fun addParsed(db: SQLiteDatabase, p0: Parsed, m: RawMessage): Long {
        val recent = near(db, p0)
        val dup = Ledger.findDuplicate(p0, m.source, recent.map { it.first }, Alert(m.source, textOf(m), m.receivedAt))
        if (dup != null) {
            val locked = recent.first { it.first.id == dup.id }.second
            var merged = Ledger.merge(dup.parsed, p0)
            if (locked) merged = merged.copy(kind = dup.parsed.kind)
            val cv = values(merged).apply { put("sources", (dup.sources + m.source).joinToString(",")) }
            // A better name may now allow a category.
            if (categoryOf(db, dup.id) in Categories.automatic) named(db, merged, m.body).let { (n, c, k) -> cv.put("name", n); cv.put("category", c); if (k != null && !locked) cv.put("kind", k.name) }
            db.update("txn", cv, "id=?", arrayOf(dup.id.toString()))
            return dup.id
        }
        var p = p0
        Ledger.findOtherLeg(p, recent.filter { !it.second }.map { it.first })?.let { (other, kind) ->
            db.update("txn", ContentValues().apply { put("kind", kind.name) }, "id=?", arrayOf(other.id.toString()))
            p = p.copy(kind = kind)
        }
        val (name, category, kind) = named(db, p, m.body)
        if (kind != null) p = p.copy(kind = kind)
        return db.insertOrThrow("txn", null, values(p.copy(counterparty = name)).apply {
            put("category", category); put("sources", m.source.name)
        })
    }

    /** What the user taught us about this payee wins over the built-in keyword list. */
    private fun named(db: SQLiteDatabase, p: Parsed, raw: String): Triple<String?, String, Kind?> {
        val key = TextTools.merchantKey(p.vpa, p.counterparty)
        if (key != null && p.kind != Kind.CASH_WITHDRAWAL) {
            db.rawQuery("SELECT name, category, kind FROM rule WHERE key=?", arrayOf(ruleKey(p.direction, p.kind, key))).use {
                if (it.moveToFirst()) return Triple(it.getString(0) ?: p.counterparty, it.getString(1), it.getString(2)?.let(Kind::valueOf))
            }
        }
        return Triple(p.counterparty, Categorizer.categorize(p, raw), null)
    }

    private fun ruleKey(d: Direction, k: Kind, key: String) = (if (d == Direction.OUT || k == Kind.REFUND) "out|" else "in|") + key

    private fun categoryOf(db: SQLiteDatabase, id: Long) =
        db.rawQuery("SELECT category FROM txn WHERE id=?", arrayOf(id.toString())).use { it.moveToFirst(); it.getString(0) }

    /** Payments close enough in time, or with the same reference, to be the same one. Second value: kind was set by the user. */
    private fun near(db: SQLiteDatabase, p: Parsed): List<Pair<LedgerEntry, Boolean>> {
        val span = 3 * 86_400_000L
        return db.rawQuery(
            "SELECT * FROM txn WHERE amount=? AND (time BETWEEN ? AND ? OR ref=?)",
            arrayOf(p.amountPaise.toString(), (p.time - span).toString(), (p.time + span).toString(), p.ref ?: "-"),
        ).use { c -> c.map { val e = entry(c); LedgerEntry(e.id, e.parsed, e.sources, alertsOf(db, e.id)) to (c.getInt(c.getColumnIndexOrThrow("kind_locked")) == 1) } }
    }

    private fun alertsOf(db: SQLiteDatabase, id: Long): List<Alert> =
        db.rawQuery("SELECT source, text, time FROM message WHERE txn_id=? AND text IS NOT NULL", arrayOf(id.toString()))
            .use { c -> c.map { Alert(Source.valueOf(c.getString(0)), c.getString(1), c.getLong(2)) } }

    private fun textOf(m: RawMessage) = listOf(m.title, m.body).filter { it.isNotBlank() }.joinToString("\n").take(1500)

    /**
     * Uses what a whole import has taught us. Some alerts leave out the account number, so if a bank has only one
     * account or card, that is the one. Money sent to one of the user's own account numbers is not spending.
     */
    @Synchronized
    fun tidy() {
        val db = writableDatabase
        var n = 0
        val known = db.rawQuery("SELECT DISTINCT bank, acct_type, last4 FROM txn WHERE bank IS NOT NULL AND last4 IS NOT NULL", null)
            .use { c -> c.map { Triple(c.getString(0), c.getString(1), c.getString(2)) } }
        known.groupBy { it.first to it.second }.forEach { (k, v) ->
            val longest = v.map { it.third }.maxBy { it.length }
            if (v.all { longest.endsWith(it.third) }) {
                n += db.update("txn", ContentValues().apply { put("last4", longest) }, "bank=? AND acct_type=? AND (last4 IS NULL OR last4<>?)", arrayOf(k.first, k.second, longest))
            }
        }
        val own = known.filter { it.second == AccountType.BANK.name }.map { it.third }.toSet()
        db.rawQuery("SELECT * FROM txn WHERE kind='NORMAL' AND kind_locked=0 AND name LIKE 'Account %'", null).use { c -> c.map { entry(c) } }
            .filter { Ledger.toOwnAccount(it.parsed, own) }
            .forEach { n += db.update("txn", ContentValues().apply { put("kind", Kind.SELF_TRANSFER.name) }, "id=?", arrayOf(it.id.toString())) }
        // A fee or payment given back that was never counted in the first place must not lower the spending.
        db.rawQuery("""SELECT id FROM txn r WHERE kind='REFUND' AND kind_locked=0 AND hidden=0 AND name IS NULL AND NOT EXISTS (SELECT 1 FROM txn o WHERE o.direction='OUT'
            AND o.kind='NORMAL' AND o.bank=r.bank AND o.amount=r.amount AND r.time-o.time BETWEEN -86400000 AND 7776000000)""", null).use { c -> c.map { it.getLong(0) } }
            .forEach { n += db.update("txn", ContentValues().apply { put("kind", Kind.RETURNED.name) }, "id=?", arrayOf(it.toString())) }
        // "*deja@okaxis": use the name an email or another payment gave for the same UPI ID.
        val named = db.rawQuery("SELECT DISTINCT vpa, name FROM txn WHERE vpa IS NOT NULL AND name IS NOT NULL", null).use { c -> c.map { c.getString(0) to c.getString(1) } }
        val hidden = db.rawQuery("SELECT * FROM txn WHERE vpa LIKE '*%' AND name IS NULL", null).use { c -> c.map { entry(c) } }
        val found = Ledger.namesForHidden(hidden.mapNotNull { it.parsed.vpa }.toSet(), named)
        for (e in hidden) {
            val p = e.parsed.copy(counterparty = found[e.parsed.vpa] ?: continue)
            val (name, category) = named(db, p, "")
            n += db.update("txn", ContentValues().apply { put("name", name); if (e.category in Categories.automatic) put("category", category) }, "id=?", arrayOf(e.id.toString()))
        }
        if (n > 0) changed()
    }

    private fun saveMessage(db: SQLiteDatabase, key: String, txn: Long?, status: String, m: RawMessage?) {
        db.insertWithOnConflict("message", null, ContentValues().apply {
            put("key", key); put("txn_id", txn); put("status", status)
            if (m != null) {
                put("source", m.source.name); put("sender", m.sender); put("time", m.receivedAt)
                put("text", textOf(m))
            }
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    // ---------- reading ----------

    fun entries(from: Long = 0, to: Long = Long.MAX_VALUE): List<Entry> =
        readableDatabase.rawQuery("SELECT * FROM txn WHERE hidden=0 AND time>=? AND time<? ORDER BY time DESC", arrayOf(from.toString(), to.toString()))
            .use { c -> c.map { entry(c) } }

    fun oldest(): Long? = readableDatabase.rawQuery("SELECT MIN(time) FROM txn WHERE hidden=0", null).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    fun origins(id: Long): List<Origin> =
        readableDatabase.rawQuery("SELECT source, sender, time, text FROM message WHERE txn_id=? AND text IS NOT NULL ORDER BY time", arrayOf(id.toString()))
            .use { c -> c.map { Origin(Source.valueOf(c.getString(0)), c.getString(1).orEmpty(), c.getLong(2), c.getString(3)) } }

    fun unclear(): List<Unclear> =
        readableDatabase.rawQuery("SELECT id, sender, text, time FROM message WHERE status='UNCLEAR' ORDER BY time DESC", null)
            .use { c -> c.map { Unclear(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)) } }

    // ---------- the user's edits ----------

    @Synchronized
    fun addManual(paise: Long, name: String, category: String, direction: Direction, time: Long, cash: Boolean, unclearId: Long? = null) {
        val p = Parsed(paise, "INR", direction, Kind.NORMAL, Account(null, null, if (cash) AccountType.CASH else AccountType.BANK), name.ifBlank { null }, null, null, time, false)
        val id = writableDatabase.insertOrThrow("txn", null, values(p).apply { put("category", category); put("sources", Source.MANUAL.name) })
        if (unclearId != null) writableDatabase.update("message", ContentValues().apply { put("status", "TXN"); put("txn_id", id) }, "id=?", arrayOf(unclearId.toString()))
        changed()
    }

    fun dismissUnclear(id: Long) {
        writableDatabase.update("message", ContentValues().apply { put("status", "DISMISSED") }, "id=?", arrayOf(id.toString()))
        changed()
    }

    @Synchronized
    fun edit(e: Entry, name: String, category: String, kind: Kind, note: String, paiseInr: Long?, applyToAll: Boolean) {
        val db = writableDatabase
        val newName = name.trim().ifEmpty { null }
        db.beginTransaction()
        try {
            db.update("txn", ContentValues().apply {
                put("name", newName); put("category", category); put("note", note.trim())
                if (kind != e.parsed.kind) { put("kind", kind.name); put("kind_locked", 1) }
                if (paiseInr != null) { put("amount", paiseInr); put("currency", "INR") }
            }, "id=?", arrayOf(e.id.toString()))
            val key = e.key
            if (applyToAll && key != null && (category != Categories.UNLABELLED || !kind.counted)) teach(db, e, key, newName, category, kind)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    }

    /** Labels every payment to one payee, now and in future. */
    @Synchronized
    fun labelAll(e: Entry, category: String) {
        val db = writableDatabase
        val key = e.key
        db.beginTransaction()
        try {
            if (key != null) teach(db, e, key, e.parsed.counterparty, category)
            db.update("txn", ContentValues().apply { put("category", category) }, "id=?", arrayOf(e.id.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    }

    /** Labels only these payments, for one-off payees that are not worth remembering. */
    @Synchronized
    fun labelOnly(ids: List<Long>, category: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { db.update("txn", ContentValues().apply { put("category", category) }, "id=?", arrayOf(it.toString())) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    }

    /** Skipped messages are only kept as "seen". This clears text left by a test build. */
    fun forgetSkipped() = writableDatabase.execSQL("UPDATE message SET text=NULL, sender=NULL WHERE status='IGNORED' AND text IS NOT NULL")

    private fun teach(db: SQLiteDatabase, e: Entry, key: String, name: String?, category: String, kind: Kind = e.parsed.kind) {
        val special = kind.name.takeIf { !kind.counted }
        val rk = ruleKey(e.parsed.direction, e.parsed.kind, key)
        db.insertWithOnConflict("rule", null, ContentValues().apply { put("key", rk); put("name", name); put("category", category); put("kind", special) }, SQLiteDatabase.CONFLICT_REPLACE)
        val same = db.rawQuery("SELECT * FROM txn WHERE hidden=0", null).use { c -> c.map { entry(c) } }
            .filter { it.key == key && it.parsed.kind != Kind.CASH_WITHDRAWAL && ruleKey(it.parsed.direction, it.parsed.kind, key) == rk }
        for (s in same) db.update("txn", ContentValues().apply { put("category", category); put("name", name); if (kind != e.parsed.kind && s.parsed.kind == e.parsed.kind) { put("kind", kind.name); put("kind_locked", 1) } }, "id=?", arrayOf(s.id.toString()))
        // The new name has its own key; remember it too so that relabelling later still works.
        TextTools.merchantKey(e.parsed.vpa, name)?.takeIf { it != key }?.let {
            db.insertWithOnConflict("rule", null, ContentValues().apply { put("key", ruleKey(e.parsed.direction, e.parsed.kind, it)); put("name", name); put("category", category); put("kind", special) }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun settled(): Set<String> = readableDatabase.rawQuery("SELECT id FROM review", null).use { c -> c.map { it.getString(0) } }.toSet()

    @Synchronized
    fun settle(d: Doubt, answer: String, note: String? = null) {
        writableDatabase.insertWithOnConflict("review", null, ContentValues().apply { put("id", d.id); put("answer", answer); put("note", note); put("time", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
        // Reported twice: keep the first.
        if (answer == "same") setHidden(d.entries.last().id, true) else changed()
    }

    /** Any payment the owner says is wrong, with the reason, so the reader can be fixed. */
    fun flag(e: Entry, note: String) {
        writableDatabase.insertWithOnConflict("review", null, ContentValues().apply { put("id", "entry:${e.id}"); put("answer", "wrong"); put("note", note); put("time", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
        changed()
    }

    /** A payment and the money that came back for it: neither counts. */
    @Synchronized
    fun cancelOut(d: Doubt) {
        val db = writableDatabase
        d.entries.forEach { db.update("txn", ContentValues().apply { put("kind", Kind.FOR_OTHERS.name); put("kind_locked", 1) }, "id=?", arrayOf(it.id.toString())) }
        settle(d, "back")
    }

    /** Test builds only: applies corrections the owner asked for, all or nothing, then keeps the file as a record. */
    @Synchronized
    fun applyCorrections() {
        val f = java.io.File(context.filesDir, "corrections.sql").takeIf { it.exists() } ?: return
        val db = writableDatabase
        db.beginTransaction()
        try { f.readLines().filter { it.isNotBlank() }.forEach(db::execSQL); db.setTransactionSuccessful() } finally { db.endTransaction() }
        f.renameTo(java.io.File(context.filesDir, "corrections-done.sql"))
        loadNames(db); changed()
    }

    /** Money that only moved between the owner's own accounts. */
    @Synchronized
    fun markOwn(d: Doubt) {
        val db = writableDatabase
        d.entries.forEach { db.update("txn", ContentValues().apply { put("kind", Kind.SELF_TRANSFER.name); put("kind_locked", 1) }, "id=?", arrayOf(it.id.toString())) }
        settle(d, "own")
    }

    fun setHidden(id: Long, hidden: Boolean) {
        writableDatabase.update("txn", ContentValues().apply { put("hidden", if (hidden) 1 else 0) }, "id=?", arrayOf(id.toString()))
        changed()
    }

    // ---------- backup ----------

    @Synchronized
    fun backupBytes(): ByteArray {
        writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        return context.getDatabasePath(DB_NAME).readBytes()
    }

    /** Checks the file in full before it replaces anything. */
    @Synchronized
    fun restore(bytes: ByteArray): Boolean {
        val tmp = context.getDatabasePath("restore-check.db").apply { parentFile?.mkdirs(); writeBytes(bytes) }
        val ok = runCatching {
            SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.version in 1..5 && db.rawQuery("SELECT COUNT(*) FROM txn t LEFT JOIN message m ON m.txn_id=t.id LEFT JOIN rule r ON 0", null).use { it.moveToFirst() } &&
                    db.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst() && it.getString(0) == "ok" }
            }
        }.getOrDefault(false)
        if (ok) {
            close()
            val live = context.getDatabasePath(DB_NAME)
            listOf("-wal", "-shm", "-journal").forEach { java.io.File(live.path + it).delete() }
            tmp.copyTo(live, overwrite = true)
            changed()
        }
        SQLiteDatabase.deleteDatabase(tmp)
        return ok
    }

    // ---------- mapping ----------

    private fun values(p: Parsed) = ContentValues().apply {
        put("amount", p.amountPaise); put("currency", p.currency); put("direction", p.direction.name); put("kind", p.kind.name)
        put("bank", p.account?.bank); put("last4", p.account?.last4); put("acct_type", p.account?.type?.name)
        put("name", p.counterparty); put("vpa", p.vpa); put("ref", p.ref); put("time", p.time); put("via_upi", if (p.viaUpi) 1 else 0)
    }

    private fun entry(c: Cursor): Entry {
        fun s(n: String): String? = c.getString(c.getColumnIndexOrThrow(n))
        fun l(n: String): Long = c.getLong(c.getColumnIndexOrThrow(n))
        val p = Parsed(
            l("amount"), s("currency")!!, Direction.valueOf(s("direction")!!), Kind.valueOf(s("kind")!!),
            s("acct_type")?.let { Account(s("bank"), s("last4"), AccountType.valueOf(it)) },
            s("name"), s("vpa"), s("ref"), l("time"), l("via_upi") == 1L,
        )
        return Entry(l("id"), p, s("category")!!, s("note") ?: "", s("sources")!!.split(',').map(Source::valueOf).toSet())
    }

    private inline fun <T> Cursor.map(f: (Cursor) -> T): List<T> = ArrayList<T>(count).also { while (moveToNext()) it += f(this) }

    companion object { const val DB_NAME = "kharcha.db" }
}
