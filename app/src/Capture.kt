package app.kharcha

import android.Manifest
import android.app.Application
import android.app.Notification
import android.content.*
import android.content.pm.PackageManager
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import app.kharcha.core.*
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class App : Application() {
    val store by lazy { Store(this) }
    val settings by lazy { Settings(this) }
    val background = Executors.newSingleThreadExecutor()

    override fun onCreate() {
        super.onCreate()
        if (!BuildConfig.KEEP_SKIPPED) background.execute { runCatching { store.forgetSkipped() } }
        if (BuildConfig.KEEP_SKIPPED) background.execute { runCatching { store.applyCorrections() }.onFailure { android.util.Log.e("kharcha", "corrections not applied", it) } }
        CatchUp.schedule(this)
    }
}

val Context.app: App get() = applicationContext as App

fun Context.canReadSms() = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED &&
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

fun Context.canReadNotifications() = packageName in NotificationManagerCompat.getEnabledListenerPackages(this)

private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

const val DAY_MS = 86_400_000L
const val FIRST_IMPORT_DAYS = 365L
const val FIRST_MAIL_DAYS = 365L

/** Raise this when the reader improves, so that past messages it skipped are read again. */
private const val READER_VERSION = 6L

// ---------- SMS ----------

object SmsInbox {
    /** Always reads from the phone's SMS inbox, so a message missed while the app was asleep is found next time. */
    @Synchronized
    fun scan(c: Context) {
        if (!c.canReadSms()) return
        if (c.app.settings.readerVersion != READER_VERSION) { c.app.store.rereadBills(); c.app.settings.smsScannedUntil = 0; c.app.settings.readerVersion = READER_VERSION }
        val started = System.currentTimeMillis()
        val since = c.app.settings.smsScannedUntil.let { if (it == 0L) started - FIRST_IMPORT_DAYS * DAY_MS else it - DAY_MS }
        // Oldest first, so later alerts can be matched to earlier ones.
        c.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body", "date"), "date>?", arrayOf(since.toString()), "date ASC",
        )?.use { cur ->
            while (cur.moveToNext()) {
                val from = cur.getString(0) ?: continue
                val body = cur.getString(1) ?: continue
                val date = cur.getLong(2)
                c.app.store.ingest(RawMessage(Source.SMS, from, "", body, date), "sms:$date:${hash(from + body)}")
            }
            c.app.settings.smsScannedUntil = started
        }
        c.app.store.tidy()
    }
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // The SMS app needs a moment to save the message before it shows up in the inbox.
        CatchUp.soon(context)
        val pending = goAsync()
        context.app.background.execute {
            try { Thread.sleep(2500); SmsInbox.scan(context) } finally { pending.finish() }
        }
    }
}

// ---------- notifications ----------

class NotificationReader : NotificationListenerService() {
    override fun onListenerConnected() {
        // Catch anything that arrived while the reader was off.
        runCatching { activeNotifications?.forEach(::read) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = read(sbn)

    private fun read(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg == GMAIL) { MailSync.soon(this); return }
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("")
        if (!Senders.isWatchedApp(pkg, label)) return

        val x = sbn.notification.extras
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (x.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: x.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        // An app may post the same notification again when it updates. Its post time slot keeps those together.
        val key = "app:$pkg:${sbn.notification.`when`.takeIf { it > 0 } ?: (sbn.postTime / 600_000)}:${hash(title + text)}"
        // Sender keeps the bank name for apps we only know by label, such as Scapia.
        val sender = if (Senders.bankFromText(pkg) == null && Regex("(?i)\\b(scapia|slice)\\b").containsMatchIn(label)) label else pkg
        app.background.execute {
            app.store.ingest(RawMessage(Source.APP, sender, title, text, sbn.postTime), key, rememberIgnored = BuildConfig.KEEP_SKIPPED)
        }
    }

    private companion object { const val GMAIL = "com.google.android.gm" }
}

// ---------- regular catch-up ----------

/** Runs twice an hour in case the phone's battery saver stopped the live capture. */
class CatchUp(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        SmsInbox.scan(applicationContext)
        if (applicationContext.canReadNotifications()) {
            runCatching { NotificationListenerService.requestRebind(ComponentName(applicationContext, NotificationReader::class.java)) }
        }
        return Result.success()
    }

    companion object {
        fun schedule(c: Context) {
            val wm = WorkManager.getInstance(c)
            wm.enqueueUniquePeriodicWork("catch-up", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<CatchUp>(30, TimeUnit.MINUTES).build())
            wm.enqueueUniquePeriodicWork(
                "mail", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MailWorker>(30, TimeUnit.MINUTES).setConstraints(MailSync.online).build(),
            )
        }

        fun soon(c: Context) = WorkManager.getInstance(c).enqueueUniqueWork(
            "catch-up-soon", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<CatchUp>().setInitialDelay(15, TimeUnit.SECONDS).build(),
        )
    }
}
