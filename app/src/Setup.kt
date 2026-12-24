package app.kharcha

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.kharcha.core.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import android.provider.Settings as Phone

@Composable
fun SettingsScreen(onTheme: (String) -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) } // refreshes the permission states when coming back from phone settings
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val sms = remember(tick) { c.canReadSms() }
    val notif = remember(tick) { c.canReadNotifications() }
    val awake = remember(tick) { c.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) }
    val askSms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        if (c.canReadSms()) c.app.background.execute { SmsInbox.scan(c) }
    }
    val appInfo = Intent(Phone.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null))

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)) {
        Row(Modifier.padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.i_chevron_left, "Back", onClick = onBack)
            Text("Settings", Modifier.padding(start = 14.dp).semantics { heading() }, style = Type.screen)
        }

        Heading("Where payments come from")
        Panel {
            Source(R.drawable.i_message_square_text, "Bank texts", if (sms) "On" else "Reads the last year, then every new text", sms, "Allow") { askSms.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)) }
            Source(R.drawable.i_bell, "App notifications", if (notif) "On, for payment and bank apps only" else "PhonePe, Paytm, CRED and bank apps", notif, "Allow") { c.startActivity(Intent(Phone.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            Mail(scope)
        }
        if (!sms || !notif) {
            Text("If Android calls the setting restricted, open app info, tap the three dots at the top right, choose \"Allow restricted settings\", then try again.", Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp), style = Type.small, color = pal.soft)
            Link("Open app info") { c.startActivity(appInfo) }
        }

        StatementSection(scope)

        val accounts = live { it.accounts() }.orEmpty()
        var naming by remember { mutableStateOf<Account?>(null) }
        if (accounts.isNotEmpty()) {
            Heading("Your cards and accounts")
            Panel { accounts.forEach { (a, n) -> Row2(if (a.type == AccountType.CREDIT_CARD) R.drawable.i_credit_card else R.drawable.i_landmark, accountLabel(a), listOfNotNull(a.bank, a.last4?.let { "ending $it" }, "$n payments").joinToString("  ·  ")) { naming = a } } }
        }
        naming?.let { a -> NameSheet(a) { naming = null } }

        Heading("Look")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val mode = c.app.settings.theme
            listOf("light" to "Light", "dark" to "Dark", "phone" to "Match phone").forEach { (k, n) -> Chip(n, mode == k) { onTheme(k) } }
        }

        Heading("Your data")
        Backup(scope)

        Heading("Keep it running")
        Panel {
            Source(R.drawable.i_battery_charging, "Battery", if (awake) "Unrestricted" else "Set battery use to Unrestricted, or the phone may stop the app", awake, "Open") { c.startActivity(appInfo) }
        }
        Text("Your payments stay on this phone. There is no server, account or tracking. The app only connects to Gmail, and only fetches mail from banks.", Modifier.padding(start = 6.dp, end = 6.dp, top = 22.dp, bottom = 40.dp), style = Type.small, color = pal.soft)
    }
}

@Composable
private fun Source(icon: Int, name: String, sub: String, on: Boolean, action: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
    Bubble(Look(icon, if (on) 150f else 262f, 0.5f)); Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) { Text(name, style = Type.strong); Text(sub, style = Type.small, color = pal.soft) }
    Spacer(Modifier.width(10.dp))
    if (on) Glyph(R.drawable.i_check, "On", tint = pal.good) else Text(action, Modifier.clip(CircleShape).background(pal.strong).clickable(onClick = onClick).padding(horizontal = 17.dp, vertical = 12.dp), style = Type.label, color = pal.onStrong)
}

@Composable
private fun Link(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Text(text, Modifier.clip(CircleShape).clickable(enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp), style = Type.label, color = if (enabled) pal.accent else pal.soft)

@Composable
private fun Mail(scope: CoroutineScope) {
    val c = LocalContext.current
    val s = c.app.settings
    var connected by remember { mutableStateOf(s.mailAddress) }
    var error by remember { mutableStateOf(s.mailError) }
    var busy by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val progress by MailSync.progress.collectAsState()
    fun sync() { busy = true; scope.launch { error = withContext(Dispatchers.IO) { MailSync.run(c) }; busy = false } }

    val last = s.mailSyncedUntil
    val state = when {
        connected == null -> "Catches payments that banks don't text about"
        progress != null -> "Reading ${progress!!.first} of ${progress!!.second}"
        busy -> "Checking…"
        error != null -> error!!
        last > 0 -> "Checked " + Instant.ofEpochMilli(last).atZone(IST).format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH))
        else -> "Not checked yet"
    }
    Source(R.drawable.i_mail, "Gmail", state, connected != null && error == null, if (connected == null) "Connect" else "Retry") { if (connected == null) open = true else sync() }
    if (connected != null) Row(Modifier.padding(start = 68.dp)) {
        Link("Check now", !busy) { sync() }; Link("Disconnect", !busy) { s.forgetMail(); connected = null; error = null }
    } else if (open) Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Google gives you a 16-letter app password that works only here. You can cancel it at any time. It needs 2-Step Verification turned on.", style = Type.small, color = pal.soft)
        Link("Create an app password") { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://myaccount.google.com/apppasswords"))) }
        Column(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).background(pal.sunk).padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Field(address, { address = it }, "Gmail address", keyboard = KeyboardOptions(keyboardType = KeyboardType.Email))
            Field(secret, { secret = it }, "App password", hide = true, keyboard = KeyboardOptions(keyboardType = KeyboardType.Password))
        }
        BigButton("Connect Gmail", enabled = '@' in address && secret.filterNot { it.isWhitespace() }.length >= 16) { s.saveMail(address, secret); secret = ""; connected = s.mailAddress; sync() }
    }
}

@Composable
private fun Backup(scope: CoroutineScope) {
    val c = LocalContext.current
    var pending by remember { mutableStateOf<Uri?>(null) }
    fun say(t: String) = Toast.makeText(c, t, Toast.LENGTH_LONG).show()
    fun write(uri: Uri?, bytes: () -> ByteArray) {
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { c.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes()) } }.isSuccess }
            say(if (ok) "Saved" else "Couldn't save the file")
        }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { write(it) { csv(c.app.store.entries()) } }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { write(it) { c.app.store.backupBytes() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    val today = LocalDate.now(IST)

    Panel {
        Row2(R.drawable.i_download, "Save a backup", "In case you lose the phone") { saveBackup.launch("kharcha-$today.backup") }
        Row2(R.drawable.i_upload, "Restore a backup", "Replaces what's here now") { pick.launch(arrayOf("*/*")) }
        Row2(R.drawable.i_table_2, "Export a spreadsheet", "CSV, for Excel or Google Sheets") { saveCsv.launch("kharcha-$today.csv") }
    }
    Text("Backups aren't encrypted, so keep them somewhere private.", Modifier.padding(start = 6.dp, top = 12.dp), style = Type.small, color = pal.soft)
    pending?.let { uri ->
        AlertDialog(
            { pending = null }, title = { Text("Replace everything?") }, containerColor = pal.card,
            text = { Text("The backup replaces all payments and labels now in the app. This can't be undone.") },
            confirmButton = {
                Link("Replace") {
                    pending = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { c.app.store.restore(c.contentResolver.openInputStream(uri)!!.use { it.readBytes() }) }.getOrDefault(false) }
                        say(if (ok) "Backup restored" else "That file isn't a Kharcha backup. Nothing was changed.")
                    }
                }
            },
            dismissButton = { Link("Cancel") { pending = null } },
        )
    }
}

/** Optional. Shows each bank's own password rule, taken from its email, next to the box for the password. */
@Composable
private fun StatementSection(scope: CoroutineScope) {
    val c = LocalContext.current; val s = c.app.settings
    var on by remember { mutableStateOf(s.statementsOn) }
    var busy by remember { mutableStateOf(false) }
    var trying by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<StatementBank?>(null) }
    val banks = live { it.statementBanks() }.orEmpty()
    val progress by Statements.progress.collectAsState()
    fun look(bank: String? = null) {
        busy = true; error = null; trying = bank
        scope.launch {
            val e = withContext(Dispatchers.IO) { bank?.let { c.app.store.retryStatements(it) }; Statements.run(c) }
            if (trying == bank) { error = e; busy = false; trying = null }
        }
    }
    LaunchedEffect(Unit) { if (on && Statements.outdated(c)) look() }

    Heading("Card statements")
    Panel {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Read statements from Gmail", style = Type.strong); Text(progress?.let { (a, b) -> "Reading $a of $b" } ?: if (busy) "Looking for statements…" else error ?: "Optional. Gives the exact bill before you pay.", style = Type.small, color = if (error != null) pal.bad else pal.soft) }
            Spacer(Modifier.width(10.dp))
            Switch(on, { on = it; s.statementsOn = it; if (it) look() else { s.forgetStatementPasswords(); Statements.forgetPictures(c) } }, colors = SwitchDefaults.colors(checkedTrackColor = pal.strong, checkedThumbColor = pal.onStrong, uncheckedTrackColor = pal.sunk, uncheckedBorderColor = androidx.compose.ui.graphics.Color.Transparent, uncheckedThumbColor = pal.soft))
        }
        if (on) banks.forEach { b ->
            val state = when { trying == b.bank -> "Trying your password…"; b.locked > 0 && b.opened == 0 -> "That password didn't open it. Tap to try again"; b.opened > 0 -> "${b.opened} read" + if (b.unread > 0) ", ${b.unread} couldn't be read" else ""; b.waiting > 0 -> "Needs its password"; b.unread > 0 -> "Opened, but the bill couldn't be read"; else -> "Needs its password" }
            Row2(R.drawable.i_receipt_text, b.bank, "${b.count} statement${if (b.count == 1) "" else "s"}  ·  $state") { if (b.opened + b.unread == 0 || b.locked + b.waiting > 0 || s.statementPassword(b.bank) != null) asking = b }
        }
    }
    if (on) Text("Passwords stay encrypted on this phone. " + (if (BuildConfig.KEEP_SKIPPED) "This test version also keeps the statements' text on the phone, to check they are read correctly. " else "Statements are opened in memory and not saved. ") + "Turning this off deletes the passwords.", Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp), style = Type.small, color = pal.soft)
    asking?.let { b ->
        var word by remember(b.bank) { mutableStateOf("") }
        var shown by remember(b.bank) { mutableStateOf(false) }
        Sheet({ asking = null }) {
            Text("${b.bank} statement password", style = Type.screen)
            Column(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).background(pal.sunk).padding(16.dp)) {
                val picture = remember(b.bank) { if (b.hint != null) null else Statements.picture(c, b.bank).takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
                Text(if (b.hint != null || picture != null) "From the bank's email" else "The email shows this in a picture", style = Type.label)
                if (picture != null) androidx.compose.foundation.Image(picture, "The bank's password rule", Modifier.fillMaxWidth().padding(top = 8.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
                else Text(b.hint ?: "It loads from the bank's website, which this app never contacts. Open the email in Gmail to see the rule.", Modifier.padding(top = 4.dp), style = Type.small)
            }
            SecretBox(shown) { word = it }
            Link(if (shown) "Hide what I typed" else "Show what I typed") { shown = !shown }
            BigButton("Save and try it", enabled = word.isNotBlank()) { s.saveStatementPassword(b.bank, word.trim()); asking = null; look(b.bank) }
        }
    }
}

/**
 * Android's own text box, because Compose offers every text field to the password manager with no way out.
 * This isn't a login, so nothing should offer to save or fill it.
 */
@Composable
private fun SecretBox(shown: Boolean, onChange: (String) -> Unit) {
    val ink = pal.ink.toArgb(); val soft = pal.soft.toArgb()
    androidx.compose.ui.viewinterop.AndroidView({ c ->
        object : android.widget.EditText(c) { override fun getAutofillType() = android.view.View.AUTOFILL_TYPE_NONE }.apply {
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            // Tells the keyboard not to learn or suggest it, without calling it a login.
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSingleLine = true; hint = "Password"; background = null; textSize = 17f
            typeface = c.resources.getFont(R.font.figtree)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, n: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) = onChange(s.toString())
            })
        }
    }, Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).background(pal.card).padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 44.dp)) { v ->
        v.setTextColor(ink); v.setHintTextColor(soft)
        val at = v.selectionStart
        v.transformationMethod = if (shown) null else android.text.method.PasswordTransformationMethod.getInstance()
        if (at >= 0) v.setSelection(at)
    }
}

@Composable
private fun NameSheet(a: Account, onClose: () -> Unit) = Sheet(onClose) {
    val store = LocalContext.current.app.store
    var name by remember { mutableStateOf(Cards.names[Cards.key(a)].orEmpty()) }
    Text("Name this ${if (a.type == AccountType.CREDIT_CARD) "card" else "account"}", style = Type.screen)
    Text(listOfNotNull(a.bank, a.last4?.let { "ending $it" }).joinToString(", ") + ". Give a replaced card the same name as the new one and they count together.", color = pal.soft)
    Field(name, { name = it }, "Name")
    BigButton("Save") { store.nameAccount(a, name); onClose() }
}

@Composable
private fun Row2(icon: Int, name: String, sub: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
    Bubble(Look(icon, 262f, 0.5f)); Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) { Text(name, style = Type.strong); Text(sub, style = Type.small, color = pal.soft) }
    Glyph(R.drawable.i_chevron_right, null, size = 18.dp, tint = pal.soft)
}

private fun csv(entries: List<Entry>): ByteArray {
    // A leading = + - @ would run as a formula in a spreadsheet, and payee names come from outside.
    fun q(s: String?) = "\"" + (s ?: "").let { if (it.firstOrNull() in listOf('=', '+', '-', '@')) "'$it" else it }.replace("\"", "\"\"") + "\""
    val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH)
    return entries.joinToString("\n", "\uFEFFDate,Name,Category,In or out,Amount,Currency,Counted,Account,UPI ID,Reference,Note\n") { e ->
        val p = e.parsed
        listOf(
            q(Instant.ofEpochMilli(p.time).atZone(IST).format(f)), q(p.counterparty), q(e.category), q(p.direction.name.lowercase()),
            "%d.%02d".format(Locale.ENGLISH, p.amountPaise / 100, p.amountPaise % 100), q(p.currency), q(if (e.counted) "yes" else "no"), q(accountLabel(p.account)), q(p.vpa), q(p.ref), q(e.note),
        ).joinToString(",")
    }.toByteArray()
}
