package app.kharcha

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.work.*
import app.kharcha.core.*
import java.security.KeyStore
import java.util.*
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.mail.*
import javax.mail.internet.InternetAddress
import javax.mail.search.*

class Settings(c: Context) {
    private val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var smsScannedUntil: Long by LongPref("sms_until")
    var mailSyncedUntil: Long by LongPref("mail_until")
    var readerVersion: Long by LongPref("reader")
    val mailAddress: String? get() = p.getString("mail_address", null)
    val mailError: String? get() = p.getString("mail_error", null)

    /** "light", "dark" or "phone". */
    var theme: String
        get() = p.getString("theme", null) ?: "light"
        set(v) = p.edit().putString("theme", v).apply()

    fun setMailError(e: String?) = p.edit().putString("mail_error", e).apply()

    fun saveMail(address: String, appPassword: String) = p.edit()
        .putString("mail_address", address.trim())
        .putString("mail_secret", Vault.seal(appPassword.filterNot { it.isWhitespace() }))
        .remove("mail_error").remove("mail_until").apply()

    fun mailPassword(): String? = p.getString("mail_secret", null)?.let { runCatching { Vault.open(it) }.getOrNull() }

    /** Reading attached card statements is optional and off at first. Each password is kept encrypted, like the Gmail one. */
    var statementsOn: Boolean
        get() = p.getBoolean("statements", false)
        set(v) = p.edit().putBoolean("statements", v).apply()

    fun statementPassword(bank: String): String? = p.getString("statement_$bank", null)?.let { runCatching { Vault.open(it) }.getOrNull() }
    fun saveStatementPassword(bank: String, password: String) = p.edit().apply { if (password.isEmpty()) remove("statement_$bank") else putString("statement_$bank", Vault.seal(password)) }.apply()
    fun forgetStatementPasswords() = p.edit().apply { p.all.keys.filter { it.startsWith("statement_") }.forEach { remove(it) } }.apply()

    fun forgetMail() = p.edit().remove("mail_address").remove("mail_secret").remove("mail_error").remove("mail_until").apply()

    var statementReader by LongPref("reader_statements")

    private inner class LongPref(val k: String) : kotlin.properties.ReadWriteProperty<Any?, Long> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = p.getLong(k, 0)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Long) = p.edit().putLong(k, value).apply()
    }
}

/** Encrypts the Gmail app password with a key that lives in the phone's secure hardware and cannot be copied out. */
internal object Vault {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("mail", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder("mail", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
        }.generateKey()
    }

    fun seal(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    fun open(s: String): String {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }
}

/** The only code in the app that uses the network. It talks to Gmail and nothing else, and never changes the mailbox. */
object MailSync {
    val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Runs shortly after something that suggests a new bank email. Repeated calls collapse into one run. */
    fun soon(c: Context) {
        if (c.app.settings.mailAddress == null) return
        WorkManager.getInstance(c).enqueueUniqueWork(
            "mail-soon", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<MailWorker>().setInitialDelay(20, TimeUnit.SECONDS).setConstraints(online).build(),
        )
    }

    /** Mails read so far and in all, during a long import. */
    val progress = kotlinx.coroutines.flow.MutableStateFlow<Pair<Int, Int>?>(null)

    /** Returns null when it worked, otherwise a message for the user. */
    @Synchronized
    fun run(c: Context): String? {
        val s = c.app.settings
        val user = s.mailAddress ?: return null
        val pass = s.mailPassword() ?: return "The saved Gmail password can't be read. Enter it again.".also(s::setMailError)
        val error = try { sync(c, user, pass); null }
        catch (e: AuthenticationFailedException) { "Gmail refused the sign-in. Check the address and use an app password, not your normal password." }
        catch (e: MessagingException) { "Couldn't reach Gmail. It will try again on its own." }
        catch (e: java.io.IOException) { "Lost the connection to Gmail. It will try again on its own." }
        s.setMailError(error)
        return error
    }

    /** Opens the mailbox read-only. */
    fun open(user: String, pass: String, use: (Folder) -> Unit) {
        val session = Session.getInstance(Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.ssl.checkserveridentity", "true")
            put("mail.imaps.connectiontimeout", "20000"); put("mail.imaps.timeout", "40000")
            put("mail.imaps.partialfetch", "false") // attachments in one go, not in 16 KB pieces
            put("mail.imaps.peek", "true") // never marks mail as read
        })
        val store = session.getStore("imaps")
        store.connect(BuildConfig.MAIL_HOST, BuildConfig.MAIL_PORT, user, pass)
        try { val folder = allMail(store); folder.open(Folder.READ_ONLY); use(folder); if (folder.isOpen) folder.close(false) } finally { store.close() }
    }

    private fun sync(c: Context, user: String, pass: String) {
        val started = System.currentTimeMillis()
        val since = c.app.settings.mailSyncedUntil.let { if (it == 0L) started - FIRST_MAIL_DAYS * DAY_MS else it - DAY_MS }
        try { open(user, pass) { folder ->
            // Gmail does the filtering. Mail from anyone else is never downloaded.
            val fromBanks = OrTerm(Senders.mailDomains.map { FromStringTerm(it) }.toTypedArray<SearchTerm>())
            val found = folder.search(AndTerm(ReceivedDateTerm(ComparisonTerm.GE, Date(since)), fromBanks))
            folder.fetch(found, FetchProfile().apply { add(FetchProfile.Item.ENVELOPE); add("Message-ID"); add("Authentication-Results") })
            val wanted = found.filter { m ->
                val id = m.getHeader("Message-ID")?.firstOrNull()
                id != null && !c.app.store.hasSeen("mail:$id") && Senders.email((m.from?.firstOrNull() as? InternetAddress)?.address.orEmpty()).trusted
            }.sortedBy { it.receivedDate ?: Date(0) }
            // Whole mails in groups: one trip to Gmail per group instead of several per mail.
            var done = 0
            for (group in wanted.chunked(20)) {
              progress.value = done to wanted.size; done += group.size
              folder.fetch(group.toTypedArray(), FetchProfile().apply { add(com.sun.mail.imap.IMAPFolder.FetchProfileItem.MESSAGE) })
              for (m in group) {
                val id = m.getHeader("Message-ID")?.firstOrNull() ?: continue
                val key = "mail:$id"
                if (c.app.store.hasSeen(key)) continue
                // Gmail records whether the sender is genuine. Skip forged ones.
                if (m.getHeader("Authentication-Results")?.any { it.contains("dmarc=fail", true) } == true) continue
                val from = (m.from?.firstOrNull() as? InternetAddress)?.address ?: continue
                if (!Senders.email(from).trusted) continue
                val time = (m.receivedDate ?: m.sentDate ?: continue).time
                val body = try { bodyOf(m) } catch (e: Exception) {
                    // A dropped connection must not make a payment email look empty and "already seen".
                    if (!folder.isOpen) throw e
                    continue
                }
                c.app.store.ingest(RawMessage(Source.EMAIL, from, m.subject.orEmpty(), body, time), key, rememberIgnored = true)
              }
            }
        } } finally { progress.value = null }
        c.app.settings.mailSyncedUntil = started
        c.app.store.tidy()
    }

    /** "All Mail" has a different name per language, so find it by its IMAP flag. Falls back to the inbox. */
    private fun allMail(store: javax.mail.Store): Folder =
        runCatching {
            store.defaultFolder.list("*").firstOrNull { (it as? com.sun.mail.imap.IMAPFolder)?.attributes?.any { a -> a.equals("\\All", true) } == true }
        }.getOrNull() ?: store.getFolder("INBOX")

    fun bodyOf(m: Part): String {
        val plain = StringBuilder(); val html = StringBuilder()
        fun walk(p: Part, depth: Int) {
            if (depth > 6 || Part.ATTACHMENT.equals(p.disposition, true)) return
            when {
                p.isMimeType("text/plain") -> plain.append(p.content as? String ?: "").append('\n')
                p.isMimeType("text/html") -> html.append(p.content as? String ?: "").append('\n')
                p.isMimeType("multipart/*") -> (p.content as? Multipart)?.let { mp -> for (i in 0 until mp.count) walk(mp.getBodyPart(i), depth + 1) }
            }
        }
        walk(m, 0)
        // Some banks send an empty or "view in browser" plain part next to the real HTML one.
        val hasAmount = Regex("(?i)(rs\\.?|inr|₹)\\s*\\d").containsMatchIn(plain)
        return if (hasAmount || html.isEmpty()) plain.toString() else TextTools.htmlToText(html.take(400_000).toString())
    }
}

class MailWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result = if (MailSync.run(applicationContext) == null && Statements.run(applicationContext) == null || runAttemptCount >= 2) Result.success() else Result.retry()
}
