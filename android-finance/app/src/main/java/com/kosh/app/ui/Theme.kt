package com.kosh.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalGroceryStore
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kosh.app.container
import com.kosh.app.core.Category
import com.kosh.app.core.Money

// Palette: UI UX Pro Max "Personal Finance Tracker" (trust blue, profit green, alert red on deep navy).
private val Blue = Color(0xFF1E40AF); private val BlueLight = Color(0xFF93B4FF)
private val Green = Color(0xFF047857); private val GreenLight = Color(0xFF34D399)
private val Red = Color(0xFFB91C1C); private val RedLight = Color(0xFFF87171)

private val LightColors = lightColorScheme(
    primary = Blue, onPrimary = Color.White, primaryContainer = Color(0xFFDCE6FF), onPrimaryContainer = Color(0xFF0B1F5C),
    secondary = Green, onSecondary = Color.White, secondaryContainer = Color(0xFFD1FAE5), onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFF92400E), tertiaryContainer = Color(0xFFFEF3C7), onTertiaryContainer = Color(0xFF78350F),
    error = Red, errorContainer = Color(0xFFFEE2E2), onErrorContainer = Color(0xFF7F1D1D),
    background = Color(0xFFF8FAFC), onBackground = Color(0xFF0F172A), surface = Color.White, onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE8ECF1), onSurfaceVariant = Color(0xFF475569), outline = Color(0xFF94A3B8), outlineVariant = Color(0xFFE2E8F0),
    surfaceContainer = Color(0xFFF1F5F9), surfaceContainerLow = Color.White, surfaceContainerHigh = Color(0xFFE8ECF1), surfaceContainerHighest = Color(0xFFE2E8F0),
)

private val DarkColors = darkColorScheme(
    primary = BlueLight, onPrimary = Color(0xFF0B1F5C), primaryContainer = Color(0xFF1E3A8A), onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = GreenLight, onSecondary = Color(0xFF052E22), secondaryContainer = Color(0xFF064E3B), onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFFFBBF24), tertiaryContainer = Color(0xFF4A3410), onTertiaryContainer = Color(0xFFFEF3C7),
    error = RedLight, errorContainer = Color(0xFF5B1616), onErrorContainer = Color(0xFFFEE2E2),
    background = Color(0xFF0F172A), onBackground = Color(0xFFF1F5F9), surface = Color(0xFF192134), onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF222C44), onSurfaceVariant = Color(0xFF94A3B8), outline = Color(0xFF64748B), outlineVariant = Color(0xFF2A3550),
    surfaceContainer = Color(0xFF151D30), surfaceContainerLow = Color(0xFF121A2B), surfaceContainerHigh = Color(0xFF1E2840), surfaceContainerHighest = Color(0xFF26314C),
)

val LocalHide = compositionLocalOf { false }
val LocalReduceMotion = compositionLocalOf { false }

/** Numbers line up in lists (tabular figures). */
val Num = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun KoshTheme(content: @Composable () -> Unit) {
    val ui by LocalContext.current.container.prefs.ui.collectAsState()
    val dark = when (ui.theme) { "DARK" -> true; "LIGHT" -> false; else -> isSystemInDarkTheme() }
    CompositionLocalProvider(LocalHide provides ui.hideAmounts, LocalReduceMotion provides ui.reduceMotion) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)),
            content = content,
        )
    }
}

@Composable fun money(paise: Long, short: Boolean = false): String = if (LocalHide.current) "₹ ••••" else if (short) Money.short(paise) else Money.fmt(paise)
@Composable fun gainColor(v: Long) = if (v >= 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error

val ChartColors = listOf(Color(0xFF3B82F6), Color(0xFF10B981), Color(0xFFF59E0B), Color(0xFFEF4444), Color(0xFF8B5CF6), Color(0xFF06B6D4), Color(0xFFEC4899), Color(0xFF84CC16), Color(0xFFF97316), Color(0xFF64748B))

fun Category.icon(): ImageVector = when (this) {
    Category.FOOD -> Icons.Filled.Restaurant; Category.GROCERIES -> Icons.Filled.LocalGroceryStore; Category.SHOPPING -> Icons.Filled.ShoppingBag
    Category.FUEL -> Icons.Filled.LocalGasStation; Category.TRAVEL -> Icons.Filled.Flight; Category.BILLS -> Icons.Filled.Receipt
    Category.RENT -> Icons.Filled.Home; Category.EMI -> Icons.Filled.AccountBalance; Category.HEALTH -> Icons.Filled.LocalHospital
    Category.EDUCATION -> Icons.Filled.School; Category.ENTERTAINMENT -> Icons.Filled.Movie; Category.SUBSCRIPTIONS -> Icons.Filled.Subscriptions
    Category.INSURANCE -> Icons.Filled.HealthAndSafety; Category.INVESTMENT -> Icons.Filled.TrendingUp; Category.FEES -> Icons.Filled.ReportProblem
    Category.TRANSFER -> Icons.Filled.SwapHoriz; Category.CARD_PAYMENT -> Icons.Filled.CreditCard; Category.CASH -> Icons.Filled.Payments
    Category.SALARY -> Icons.Filled.Work; Category.DIVIDEND -> Icons.Filled.Savings; Category.INTEREST -> Icons.Filled.Percent
    Category.REFUND -> Icons.Filled.Undo; Category.OTHER_INCOME -> Icons.Filled.AttachMoney; Category.OTHER -> Icons.Filled.MoreHoriz
}

fun Category.color(): Color = ChartColors[ordinal % ChartColors.size]

@Composable
fun CategoryBadge(c: Category, size: Int = 40) {
    Box(Modifier.size(size.dp).background(c.color().copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(c.icon(), contentDescription = null, tint = c.color(), modifier = Modifier.size((size * 0.55).dp))
    }
}

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { heading() })
                action?.invoke()
            }
            if (title != null) Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface, sub: String? = null) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge.merge(Num), fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall.merge(Num), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A row with a leading badge, a title/subtitle and a trailing amount; 56 dp minimum touch height. */
@Composable
fun MoneyRow(title: String, subtitle: String, amount: String, amountColor: Color = MaterialTheme.colorScheme.onSurface, lead: @Composable (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead != null) { lead(); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(amount, style = MaterialTheme.typography.bodyLarge.merge(Num), fontWeight = FontWeight.Medium, color = amountColor, textAlign = TextAlign.End)
    }
}

/** Spending by category as a ring, with the total in the middle. Screen readers get the figures as text. */
@Composable
fun Donut(slices: List<Pair<Category, Long>>, centre: String, modifier: Modifier = Modifier) {
    val total = slices.sumOf { it.second }.coerceAtLeast(1)
    var started by remember { mutableStateOf(false) }
    val anim by animateFloatAsState(if (started) 1f else 0f, if (LocalReduceMotion.current) tween(0) else tween(700), label = "donut")
    androidx.compose.runtime.LaunchedEffect(Unit) { started = true }
    val track = MaterialTheme.colorScheme.surfaceVariant
    val desc = slices.joinToString { "${it.first.label} ${it.second * 100 / total}%" }
    Box(modifier.size(160.dp).semantics { contentDescription = "Spending by category: $desc" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            val stroke = 22.dp.toPx()
            val arc = Size(size.width - stroke, size.height - stroke)
            val tl = Offset(stroke / 2, stroke / 2)
            drawArc(track, 0f, 360f, false, tl, arc, style = Stroke(stroke))
            var start = -90f
            slices.forEach { (c, v) ->
                val sweep = 360f * v / total * anim
                drawArc(c.color(), start, (sweep - 1.5f).coerceAtLeast(0.5f), false, tl, arc, style = Stroke(stroke, cap = StrokeCap.Butt))
                start += sweep
            }
        }
        Text(centre, style = MaterialTheme.typography.titleMedium.merge(Num), fontWeight = FontWeight.Bold)
    }
}

/** Monthly bars: spent (blue) beside earned (green). */
@Composable
fun MonthBars(data: List<Triple<String, Long, Long>>, modifier: Modifier = Modifier) {
    val max = data.maxOfOrNull { maxOf(it.second, it.third) }?.coerceAtLeast(1) ?: 1
    val spend = MaterialTheme.colorScheme.primary; val earn = MaterialTheme.colorScheme.secondary
    val hide = LocalHide.current
    Column(modifier.semantics { contentDescription = data.joinToString { "${it.first}: spent ${if (hide) "hidden" else Money.fmt(it.second)}, earned ${if (hide) "hidden" else Money.fmt(it.third)}" } }) {
        Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
            data.forEach { (_, s, e) ->
                Row(verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.width(10.dp).height((110f * s / max).coerceAtLeast(2f).dp).background(spend, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                    Spacer(Modifier.width(3.dp))
                    Box(Modifier.width(10.dp).height((110f * e / max).coerceAtLeast(2f).dp).background(earn, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            data.forEach { Text(it.first, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
fun BudgetBar(spent: Long, limit: Long) {
    val f = if (limit > 0) spent.toFloat() / limit else 0f
    LinearProgressIndicator(
        progress = { f.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(6.dp),
        color = when { f > 1f -> MaterialTheme.colorScheme.error; f > 0.8f -> MaterialTheme.colorScheme.tertiary; else -> MaterialTheme.colorScheme.secondary },
        trackColor = MaterialTheme.colorScheme.surfaceVariant, strokeCap = StrokeCap.Round,
    )
}

@Composable
fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
fun LockScreen(onUnlock: ((String) -> Unit) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("Kosh is locked", style = MaterialTheme.typography.headlineSmall)
        Text("Unlock with your fingerprint, face or screen lock.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(24.dp))
        Button(onClick = { error = null; onUnlock { error = it } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Unlock") }
    }
}
