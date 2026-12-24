package app.kharcha

import android.content.Context
import app.kharcha.core.*
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.*
import javax.mail.*
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeUtility
import javax.mail.search.*

/** What is known about one bank's statement emails. */
class StatementBank(val bank: String, val count: Int, val opened: Int, val locked: Int, val unread: Int, val waiting: Int, val hint: String?)

/**
 * Optional: opens the card statements that banks attach to their emails. Off until the owner turns it on.
 * Files are opened in memory on the phone and are not kept; only the bill's amount and dates are.
 */
object Statements {
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)
    private const val DAYS = 400L
    /** Raise when the reader improves, so statements it could not read are tried again. */
    private const val READER = 6L
    private val turn = java.util.concurrent.atomic.AtomicInteger()

    /** Returns null when it worked, otherwise a message for the user. */
    fun run(c: Context): String? {
        // A newer request, such as a password just typed, takes over from a scan that is still going.
        val mine = turn.incrementAndGet()
        return synchronized(this) { if (mine == turn.get()) runNow(c, mine) else null }
    }

    fun outdated(c: Context) = c.app.settings.statementReader != READER

    private fun runNow(c: Context, mine: Int): String? {
        val s = c.app.settings
        if (!s.statementsOn) return null
        val user = s.mailAddress ?: return "Connect Gmail first."
        val pass = s.mailPassword() ?: return "The saved Gmail password can't be read. Enter it again."
        return try { scan(c, user, pass, mine); null }
        catch (e: AuthenticationFailedException) { "Gmail refused the sign-in." }
        catch (e: MessagingException) { "Couldn't reach Gmail. Try again in a moment." }
        catch (e: java.io.IOException) { "Lost the connection to Gmail. Try again in a moment." }
        finally { progress.value = null }
    }

    private fun scan(c: Context, user: String, pass: String, mine: Int) {
        val db = c.app.store; val s = c.app.settings
        if (s.statementReader != READER) { db.forgetStatements(); s.statementReader = READER }
        MailSync.open(user, pass) { folder ->
            val from = OrTerm(Senders.mailDomains.map { FromStringTerm(it) }.toTypedArray<SearchTerm>())
            val found = folder.search(AndTerm(arrayOf(ReceivedDateTerm(ComparisonTerm.GE, Date(System.currentTimeMillis() - DAYS * DAY_MS)), SubjectTerm("statement"), from)))
            folder.fetch(found, FetchProfile().apply { add(FetchProfile.Item.ENVELOPE); add("Message-ID"); add("Authentication-Results") })
            val todo = found.mapNotNull { m ->
                val id = m.getHeader("Message-ID")?.firstOrNull() ?: return@mapNotNull null
                if (m.getHeader("Authentication-Results")?.any { it.contains("dmarc=fail", true) } == true) return@mapNotNull null
                val bank = Senders.email((m.from?.firstOrNull() as? InternetAddress)?.address.orEmpty()).bank?.let { if (it == "Federal Bank") "Scapia" else it } ?: return@mapNotNull null
                val subject = m.subject.orEmpty()
                // Bank account statements are left alone: only card bills are wanted here.
                if (!subject.contains("card", true) && bank !in setOf("SBI Card")) return@mapNotNull null
                val was = db.statementState(id)
                // Look again only if a password was added since.
                if (was != null && (was != "FOUND" || s.statementPassword(bank) == null)) return@mapNotNull null
                Triple(id, bank, m)
            }.sortedByDescending { it.third.receivedDate ?: Date(0) }
            val lockedBanks = HashSet<String>()
            todo.forEachIndexed { i, (id, bank, m) ->
                if (mine != turn.get()) return@open
                progress.value = i to todo.size
                val password = s.statementPassword(bank)
                val time = (m.receivedDate ?: m.sentDate ?: return@forEachIndexed).time
                // Without a password, one locked file is enough to know the bank locks them all. The rest wait, unopened.
                if (password == null && bank in lockedBanks) { db.saveStatement(id, bank, time, "FOUND", null, null); return@forEachIndexed }
                val body = MailSync.bodyOf(m)
                val hint = StatementReader.passwordHint(body)
                val file = pdf(m, 0)
                if (file != null && hint == null && password == null) savePicture(c, bank, m)
                if (file == null) { db.saveStatement(id, bank, time, "NONE", hint, null); return@forEachIndexed }
                val text = try { textOf(c, file, password.orEmpty()) } catch (e: InvalidPasswordException) { if (password == null) lockedBanks += bank; db.saveStatement(id, bank, time, if (password == null) "FOUND" else "LOCKED", hint, if (BuildConfig.KEEP_SKIPPED && hint == null) pictures(m) + "BODY\n" + body else null); return@forEachIndexed }
                catch (e: java.io.IOException) { db.saveStatement(id, bank, time, "UNREAD", hint, null); return@forEachIndexed }
                // Scapia sends one statement for both its cards, and some banks' alerts never show a card number.
                val cards = db.creditCards(bank); val numbers = cards.filterNotNull()
                val last4 = if (bank == "Scapia" || cards.isNotEmpty() && numbers.isEmpty()) null else StatementReader.card(text, m.subject.orEmpty() + "\n" + body, numbers)
                val sure = last4 != null || bank == "Scapia" || numbers.isEmpty()
                val bill = if (sure) StatementReader.read(text, bank, last4, time) else null
                if (bill != null) db.saveStatementBill(bill, (m.from?.firstOrNull() as? InternetAddress)?.address.orEmpty(), "From the attached statement. Total due ${money(bill.totalPaise)}" + (bill.minPaise?.let { ", minimum ${money(it)}" } ?: "") + ", pay by ${bill.due.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))}.\n${m.subject.orEmpty()}")
                if (sure && bank in ChargeReader.banks) db.saveCharges(id, Account(bank, last4, AccountType.CREDIT_CARD), time, (m.from?.firstOrNull() as? InternetAddress)?.address.orEmpty(), ChargeReader.read(text, bank))
                db.saveStatement(id, bank, time, if (bill != null || StatementReader.nothingToPay(text)) "OPENED" else "UNREAD", hint, text.takeIf { BuildConfig.KEEP_SKIPPED })
            }
        }
    }

    fun picture(c: Context, bank: String) = java.io.File(c.filesDir, "hints/$bank")
    fun forgetPictures(c: Context) { java.io.File(c.filesDir, "hints").deleteRecursively() }

    /** Some banks write the password rule in a picture. If that picture came inside the email, keep it to show. Nothing is loaded from the internet. */
    private fun savePicture(c: Context, bank: String, m: Part) {
        var id: String? = null; val inside = ArrayList<Pair<String, Part>>()
        fun walk(p: Part, d: Int) {
            if (d > 6) return
            when {
                p.isMimeType("multipart/*") -> (p.content as? Multipart)?.let { mp -> for (i in 0 until mp.count) walk(mp.getBodyPart(i), d + 1) }
                p.isMimeType("text/html") -> if (id == null) id = Regex("(?is)<img\\b[^>]*>").findAll(p.content as? String ?: "").map { it.value }
                    .firstOrNull { Regex("(?is)\\balt\\s*=\\s*(?:\"[^\"]*password|'[^']*password)").containsMatchIn(it) }?.let { Regex("(?i)cid:([^\"'> ]+)").find(it)?.groupValues?.get(1) }
                p.isMimeType("image/*") -> p.getHeader("Content-ID")?.firstOrNull()?.let { inside += it.trim('<', '>', ' ') to p }
            }
        }
        walk(m, 0)
        val part = inside.firstOrNull { it.first.equals(id, true) }?.second ?: return
        if (part.size > 2_000_000) return
        picture(c, bank).apply { parentFile?.mkdirs(); writeBytes(part.inputStream.use { it.readBytes() }) }
    }

    /** Checking only: which pictures an email has, since some banks put the password rule in one. */
    private fun pictures(m: Part): String {
        val out = StringBuilder()
        fun walk(p: Part, d: Int) {
            if (d > 6) return
            if (p.isMimeType("multipart/*")) { (p.content as? Multipart)?.let { mp -> for (i in 0 until mp.count) walk(mp.getBodyPart(i), d + 1) }; return }
            out.append("PART ").append(p.contentType.substringBefore(';')).append(' ').append(p.size).append(' ').append(p.disposition).append('\n')
            if (p.isMimeType("text/html")) Regex("(?is)<img\\b[^>]*>").findAll(p.content as? String ?: "").forEach { t ->
                fun a(n: String) = Regex("(?is)\\b$n\\s*=\\s*[\"']?([^\"'>]*)").find(t.value)?.groupValues?.get(1).orEmpty()
                out.append("IMG ").append(a("src").substringBefore('?').let { if (Regex("(?i)^https?://[^/]*\\.bank\\.in/").containsMatchIn(it)) it.take(400) else it.take(40) }).append(" | ").append(a("width")).append('x').append(a("height")).append(" | ").append(a("alt").take(200)).append('\n')
            }
        }
        runCatching { walk(m, 0) }
        return out.toString()
    }

    private fun textOf(c: Context, file: ByteArray, password: String): String {
        PDFBoxResourceLoader.init(c.applicationContext)
        return PDDocument.load(file, password).use { d -> PDFTextStripper().apply { sortByPosition = true; startPage = 1; endPage = minOf(12, d.numberOfPages) }.getText(d) }
    }

    /** The first PDF attached to the mail, if any. Very large files are skipped. */
    private fun pdf(p: Part, depth: Int): ByteArray? {
        if (depth > 6) return null
        if (p.isMimeType("multipart/*")) { val mp = p.content as? Multipart ?: return null; return (0 until mp.count).firstNotNullOfOrNull { pdf(mp.getBodyPart(it), depth + 1) } }
        val name = p.fileName?.let { runCatching { MimeUtility.decodeText(it) }.getOrDefault(it) }.orEmpty()
        if (!p.isMimeType("application/pdf") && !name.endsWith(".pdf", true) || p.size > 12_000_000) return null
        return p.inputStream.use { it.readBytes() }
    }
}
