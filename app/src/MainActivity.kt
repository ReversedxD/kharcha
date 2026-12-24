package app.kharcha

import android.os.Bundle
import androidx.activity.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.kharcha.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.*

val IST: ZoneId = ZoneId.of("Asia/Kolkata")
fun YearMonth.start(): Long = atDay(1).atStartOfDay(IST).toInstant().toEpochMilli()
fun Long.date(): LocalDate = Instant.ofEpochMilli(this).atZone(IST).toLocalDate()

/** Reloads from the database whenever anything changes. */
@Composable
fun <T> live(vararg keys: Any?, load: (Store) -> T): T? {
    val store = LocalContext.current.app.store
    val state = remember { mutableStateOf<T?>(null) }
    // Finishes each load before starting the next, so a long import can't keep a screen empty.
    LaunchedEffect(*keys) { store.version.collect { state.value = withContext(Dispatchers.IO) { load(store) } } }
    return state.value
}

data class Filter(val category: String? = null, val account: String? = null)

private enum class Page { HOME, ACTUAL, PATTERNS, PAYMENTS, LABEL, REVIEW, CARDS, SETTINGS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var mode by remember { mutableStateOf(app.settings.theme) }
            val dark = mode == "dark" || mode == "phone" && isSystemInDarkTheme()
            LaunchedEffect(dark) {
                val clear = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                enableEdgeToEdge(bars, bars)
            }
            KharchaTheme(mode) { Root { mode = it; app.settings.theme = it } }
        }
    }

    override fun onResume() {
        super.onResume()
        app.background.execute { SmsInbox.scan(this) }
        MailSync.soon(this)
    }
}

@Composable
private fun Root(onTheme: (String) -> Unit) {
    val c = LocalContext.current
    var page by rememberSaveable { mutableStateOf(if (c.canReadSms() || c.canReadNotifications()) Page.HOME else Page.SETTINGS) }
    var monthText by rememberSaveable { mutableStateOf(YearMonth.now(IST).toString()) }
    val month = YearMonth.parse(monthText)
    var filter by remember { mutableStateOf(Filter()) }
    var card by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Entry?>(null) }
    var adding by remember { mutableStateOf(false) }

    BackHandler(page != Page.HOME) { page = Page.HOME }

    Box(Modifier.fillMaxSize().background(pal.bg)) {
        AnimatedContent(page, transitionSpec = {
            val forward = targetState.ordinal > initialState.ordinal
            (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { if (forward) it / 12 else -it / 12 }) togetherWith fadeOut(tween(120))
        }, label = "page") { p ->
            when (p) {
                Page.HOME -> HomeScreen(month, { monthText = it.toString() }, { page = Page.LABEL }, { page = Page.REVIEW }, { page = Page.SETTINGS }, { filter = it; page = Page.PAYMENTS }, { card = it; page = Page.CARDS }, { editing = it })
                Page.ACTUAL -> ActualScreen(month, { monthText = it.toString() }, { page = Page.REVIEW }) { editing = it }
                Page.PATTERNS -> PatternsScreen { editing = it }
                Page.PAYMENTS -> PaymentsScreen(month, { monthText = it.toString() }, filter, { filter = it }) { editing = it }
                Page.LABEL -> LabelScreen { page = Page.HOME }
                Page.REVIEW -> ReviewScreen { page = Page.HOME }
                Page.CARDS -> CardsScreen(card, { card = it }, { editing = it }) { page = Page.HOME }
                Page.SETTINGS -> SettingsScreen(onTheme) { page = Page.HOME }
            }
        }
        // Keeps scrolling text from running into the clock.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(pal.bg.copy(alpha = 0.94f)))
        if (page <= Page.PAYMENTS) {
            // Lists fade out behind the bar instead of ending at a hard edge.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(128.dp).background(Brush.verticalGradient(listOf(pal.bg.copy(alpha = 0f), pal.bg))))
            Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.shadow(18.dp, CircleShape, ambientColor = pal.fold, spotColor = pal.fold).clip(CircleShape).background(pal.card).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Tab(R.drawable.i_house, "Home", page == Page.HOME) { page = Page.HOME }
                    Tab(R.drawable.i_wallet, "Actual", page == Page.ACTUAL) { page = Page.ACTUAL }
                    Tab(R.drawable.i_repeat, "Patterns", page == Page.PATTERNS) { page = Page.PATTERNS }
                    Tab(R.drawable.i_receipt_indian_rupee, "Payments", page == Page.PAYMENTS) { filter = Filter(); page = Page.PAYMENTS }
                }
                Box(
                    Modifier.shadow(18.dp, CircleShape, ambientColor = pal.fold, spotColor = pal.fold).size(60.dp).clip(CircleShape).background(pal.strong).clickable(role = Role.Button) { adding = true },
                    contentAlignment = Alignment.Center,
                ) { Glyph(R.drawable.i_plus, "Add cash", size = 24.dp, tint = pal.onStrong) }
            }
        }
    }
    editing?.let { EditSheet(it) { editing = null } }
    if (adding) AddSheet(null) { adding = false }
}

@Composable
private fun Tab(icon: Int, name: String, on: Boolean, onClick: () -> Unit) = Row(
    Modifier.height(48.dp).clip(CircleShape).background(if (on) pal.satin[0] else Color.Transparent).selectable(on, role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp).animateContentSize(),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Glyph(icon, if (on) null else name, size = 21.dp, tint = if (on) pal.ink else pal.soft)
    if (on) Text(name, style = Type.label)
}
