package app.kharcha

import androidx.annotation.DrawableRes
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import app.kharcha.core.*

// ---------- colour ----------

/** The app's own palette: pearl off-white, aubergine ink and satin lilac, with a pastel per category. */
@Immutable
class Palette(
    val dark: Boolean,
    val bg: Color, val card: Color, val sunk: Color, val line: Color,
    val ink: Color, val soft: Color,
    /** Filled buttons and the selected tab. */
    val strong: Color, val onStrong: Color,
    val accent: Color, val good: Color, val bad: Color,
    val satin: List<Color>, val sheen: Color, val fold: Color,
)

private val Day = Palette(
    dark = false, bg = Color(0xFFF7F5F8), card = Color(0xFFFFFFFF), sunk = Color(0xFFEFEBF3), line = Color(0xFFE8E3EE),
    ink = Color(0xFF241A35), soft = Color(0xFF6B6180), strong = Color(0xFF2B1F42), onStrong = Color(0xFFFBF9FD),
    accent = Color(0xFF6A4FC4), good = Color(0xFF2C7255), bad = Color(0xFFA93B55),
    satin = listOf(Color(0xFFD9CDF6), Color(0xFFE9DEF8), Color(0xFFF7E8EE), Color(0xFFDDD6F8)), sheen = Color.White, fold = Color(0xFF8E74D6),
)
private val Night = Palette(
    dark = true, bg = Color(0xFF14101C), card = Color(0xFF1F1A2A), sunk = Color(0xFF2A2438), line = Color(0xFF302940),
    ink = Color(0xFFF3EEF9), soft = Color(0xFFADA3C0), strong = Color(0xFFD9CDF6), onStrong = Color(0xFF241A35),
    accent = Color(0xFFBBA7F5), good = Color(0xFF8FD3B4), bad = Color(0xFFF2A0B3),
    satin = listOf(Color(0xFF3B2F5F), Color(0xFF4A3B70), Color(0xFF5B4465), Color(0xFF382E5E)), sheen = Color(0xFFE9DEF8), fold = Color(0xFF0E0A16),
)

val LocalPalette = staticCompositionLocalOf { Day }
val pal: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current

// ---------- type ----------

@OptIn(ExperimentalTextApi::class)
private fun face(res: Int, vararg w: Int) = FontFamily(w.map { Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })

private val Display = face(R.font.bricolage, 500, 600, 700)
private val Body = face(R.font.figtree, 400, 500, 600)

object Type {
    val hero = TextStyle(fontFamily = Display, fontWeight = FontWeight(600), fontSize = 52.sp, lineHeight = 56.sp, letterSpacing = (-1.2).sp)
    val screen = TextStyle(fontFamily = Display, fontWeight = FontWeight(600), fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp)
    val title = TextStyle(fontFamily = Display, fontWeight = FontWeight(600), fontSize = 19.sp, lineHeight = 25.sp, letterSpacing = 0.sp)
    /** Amounts line up in columns, so their digits are all one width. */
    val amount = TextStyle(fontFamily = Display, fontWeight = FontWeight(500), fontSize = 17.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum")
    val body = TextStyle(fontFamily = Body, fontWeight = FontWeight(400), fontSize = 16.sp, lineHeight = 23.sp)
    val strong = TextStyle(fontFamily = Body, fontWeight = FontWeight(600), fontSize = 16.sp, lineHeight = 22.sp)
    val small = TextStyle(fontFamily = Body, fontWeight = FontWeight(400), fontSize = 14.sp, lineHeight = 19.sp)
    val label = TextStyle(fontFamily = Body, fontWeight = FontWeight(600), fontSize = 14.sp, lineHeight = 18.sp)
}

@Composable
fun KharchaTheme(mode: String, content: @Composable () -> Unit) {
    val p = when (mode) { "dark" -> Night; "phone" -> if (isSystemInDarkTheme()) Night else Day; else -> Day }
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    // Material parts (sheets, fields, menus) take the same colours.
    val scheme = base.copy(
        primary = p.accent, onPrimary = p.onStrong, secondary = p.accent, background = p.bg, surface = p.bg, onBackground = p.ink, onSurface = p.ink,
        onSurfaceVariant = p.soft, surfaceVariant = p.sunk, outline = p.soft, outlineVariant = p.line, error = p.bad,
        surfaceContainer = p.card, surfaceContainerLow = p.bg, surfaceContainerHigh = p.card, surfaceContainerHighest = p.sunk,
        primaryContainer = p.satin[0], onPrimaryContainer = p.ink, secondaryContainer = p.satin[0], onSecondaryContainer = p.ink,
    )
    val type = Typography(bodyLarge = Type.body, bodyMedium = Type.body, bodySmall = Type.small, labelLarge = Type.label, titleLarge = Type.title, titleMedium = Type.title, headlineSmall = Type.screen)
    CompositionLocalProvider(LocalPalette provides p, LocalTextStyle provides Type.body.copy(color = p.ink), LocalContentColor provides p.ink) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}

// ---------- satin ----------

/** Folded satin, drawn from gradients: no image files, and it is only worked out again when the size changes. */
fun Modifier.satin(p: Palette) = drawWithCache {
    val (w, h) = size
    val base = Brush.linearGradient(0f to p.satin[0], 0.4f to p.satin[1], 0.68f to p.satin[2], 1f to p.satin[3], start = Offset(0f, 0f), end = Offset(w, h))
    // Each fold is a soft lit band with a shaded edge under it.
    val folds = listOf(Triple(0.10f, 0.34f, 0.42f), Triple(0.42f, 0.30f, 0.30f), Triple(0.74f, 0.36f, 0.36f)).map { (y, tall, light) ->
        val top = h * y; val t = h * tall
        val path = Path().apply {
            moveTo(-w * 0.05f, top + t * 0.55f)
            cubicTo(w * 0.28f, top - t * 0.75f, w * 0.55f, top + t * 1.05f, w * 1.05f, top - t * 0.25f)
            lineTo(w * 1.05f, top + t * 0.75f)
            cubicTo(w * 0.62f, top + t * 1.9f, w * 0.30f, top + t * 0.35f, -w * 0.05f, top + t * 1.5f)
            close()
        }
        val lit = p.sheen.copy(alpha = light * if (p.dark) 0.22f else 1f)
        path to Brush.linearGradient(0f to lit, 0.45f to lit.copy(alpha = lit.alpha * 0.25f), 0.8f to Color.Transparent, 1f to p.fold.copy(alpha = if (p.dark) 0.30f else 0.10f), start = Offset(w * 0.35f, top - t * 0.2f), end = Offset(w * 0.55f, top + t * 1.35f))
    }
    onDrawBehind {
        drawRect(base)
        folds.forEach { (path, brush) -> drawPath(path, brush) }
    }
}

// ---------- category looks ----------

class Look(@DrawableRes val icon: Int, private val hue: Float, private val sat: Float = 0.62f) {
    @Composable @ReadOnlyComposable fun back(): Color = if (pal.dark) Color.hsl(hue, sat * 0.42f, 0.24f) else Color.hsl(hue, sat, 0.90f)
    @Composable @ReadOnlyComposable fun front(): Color = if (pal.dark) Color.hsl(hue, sat * 0.9f, 0.80f) else Color.hsl(hue, sat * 0.72f, 0.32f)
    /** For bars: strong enough to tell apart, still pastel. */
    @Composable @ReadOnlyComposable fun bar(): Color = if (pal.dark) Color.hsl(hue, sat * 0.75f, 0.66f) else Color.hsl(hue, sat * 0.95f, 0.74f)
}

private val looks = mapOf(
    "Food & dining" to Look(R.drawable.i_utensils, 22f, 0.85f), "Groceries" to Look(R.drawable.i_shopping_basket, 105f, 0.42f),
    "Transport" to Look(R.drawable.i_car, 205f, 0.70f), "Travel" to Look(R.drawable.i_plane, 228f, 0.72f),
    "Shopping" to Look(R.drawable.i_shopping_bag, 330f, 0.70f), "Bills & utilities" to Look(R.drawable.i_receipt_text, 46f, 0.80f),
    "Rent & home" to Look(R.drawable.i_house, 12f, 0.45f), "Entertainment" to Look(R.drawable.i_clapperboard, 292f, 0.55f),
    "Subscriptions" to Look(R.drawable.i_repeat, 262f, 0.72f), "Health" to Look(R.drawable.i_heart_pulse, 165f, 0.45f),
    "Personal care" to Look(R.drawable.i_sparkles, 348f, 0.65f), "Education" to Look(R.drawable.i_graduation_cap, 190f, 0.50f),
    "Family" to Look(R.drawable.i_users, 5f, 0.75f), "Friends & shared costs" to Look(R.drawable.i_arrow_left_right, 38f, 0.70f), "From family" to Look(R.drawable.i_users, 5f, 0.60f), "Fees & charges" to Look(R.drawable.i_percent, 30f, 0.25f),
    Categories.INVESTMENTS to Look(R.drawable.i_trending_up, 150f, 0.40f), Categories.UPI to Look(R.drawable.i_send, 250f, 0.45f),
    Categories.CASH to Look(R.drawable.i_banknote, 80f, 0.38f), "Other" to Look(R.drawable.i_shapes, 270f, 0.12f),
    Categories.UNLABELLED to Look(R.drawable.i_tag, 270f, 0.18f),
    "Salary" to Look(R.drawable.i_briefcase, 150f, 0.45f), "From people" to Look(R.drawable.i_users, 150f, 0.35f), "Interest" to Look(R.drawable.i_piggy_bank, 165f, 0.40f),
    "Cashback" to Look(R.drawable.i_gift, 340f, 0.60f), "Other income" to Look(R.drawable.i_arrow_down_left, 150f, 0.30f),
)

fun look(category: String): Look = looks[category] ?: looks.getValue("Other")

fun look(e: Entry): Look = when (e.parsed.kind) {
    Kind.CARD_BILL -> Look(R.drawable.i_credit_card, 270f, 0.12f)
    Kind.SELF_TRANSFER -> Look(R.drawable.i_arrow_left_right, 270f, 0.12f)
    Kind.FOR_OTHERS -> Look(R.drawable.i_users, 38f, 0.55f)
    Kind.RETURNED -> Look(R.drawable.i_undo_2, 270f, 0.12f)
    Kind.REFUND -> Look(R.drawable.i_undo_2, 150f, 0.40f)
    else -> look(e.category)
}

// ---------- small parts ----------

@Composable
fun Glyph(@DrawableRes icon: Int, label: String?, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = LocalContentColor.current) =
    Icon(painterResource(icon), label, modifier.size(size), tint = tint)

@Composable
fun Bubble(l: Look, size: Dp = 44.dp) = Box(Modifier.size(size).background(l.back(), CircleShape), contentAlignment = Alignment.Center) {
    Glyph(l.icon, null, size = size * 0.46f, tint = l.front())
}

/** Presses sink slightly instead of rippling. */
@Composable
fun Modifier.tap(role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.97f else 1f, label = "press")
    return graphicsLayer { scaleX = s; scaleY = s }.clickable(source, null, role = role, onClick = onClick)
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(pal.card).padding(vertical = 8.dp), content = content)

@Composable
fun Heading(t: String, action: String? = null, onAction: () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 30.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(t, Modifier.weight(1f).semantics { heading() }, style = Type.title)
    if (action != null) Text(action, Modifier.clip(CircleShape).clickable(onClick = onAction).padding(horizontal = 10.dp, vertical = 6.dp), style = Type.label, color = pal.accent)
}

@Composable
fun Chip(text: String, on: Boolean, @DrawableRes icon: Int? = null, trailing: Int? = null, onClick: () -> Unit) = Row(
    Modifier.heightIn(min = 42.dp).clip(CircleShape).background(if (on) pal.strong else pal.card).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 15.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
) {
    val c = if (on) pal.onStrong else pal.ink
    if (icon != null) Glyph(icon, null, size = 17.dp, tint = c)
    Text(text, style = Type.label, color = c, maxLines = 1)
    if (trailing != null) Glyph(trailing, null, size = 15.dp, tint = c)
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(if (enabled) pal.strong else pal.sunk).clickable(enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center,
) { Text(text, style = Type.strong, color = if (enabled) pal.onStrong else pal.soft) }

@Composable
fun RoundButton(@DrawableRes icon: Int, label: String, enabled: Boolean = true, back: Color = pal.card, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).clip(CircleShape).background(back).clickable(enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, label, size = 20.dp, tint = if (enabled) pal.ink else pal.soft.copy(alpha = 0.45f)) }

@Composable
fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, error: Boolean = false, icon: Int? = null, keyboard: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default, hide: Boolean = false, single: Boolean = true) =
    TextField(
        value, onChange, modifier.fillMaxWidth(), label = if (icon == null) ({ Text(hint) }) else null, placeholder = if (icon != null) ({ Text(hint) }) else null,
        leadingIcon = icon?.let { { Glyph(it, null, size = 19.dp, tint = pal.soft) } },
        trailingIcon = if (icon != null && value.isNotEmpty()) ({ IconButton({ onChange("") }) { Glyph(R.drawable.i_x, "Clear", size = 18.dp, tint = pal.soft) } }) else null,
        isError = error, singleLine = single, keyboardOptions = keyboard, shape = RoundedCornerShape(if (icon != null) 28.dp else 20.dp), textStyle = Type.body,
        visualTransformation = if (hide) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = pal.card, unfocusedContainerColor = pal.card, errorContainerColor = pal.card, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent, focusedLabelColor = pal.accent, unfocusedLabelColor = pal.soft, cursorColor = pal.accent, focusedPlaceholderColor = pal.soft, unfocusedPlaceholderColor = pal.soft,
        ),
    )
