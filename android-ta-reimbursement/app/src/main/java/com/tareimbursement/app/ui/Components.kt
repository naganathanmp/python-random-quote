package com.tareimbursement.app.ui

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tareimbursement.app.core.AmountWords
import com.tareimbursement.app.core.ClaimStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val d = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
    private val short = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH)
    private val dt = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH)
    fun date(x: LocalDate?) = x?.format(d) ?: "No date"
    fun shortDate(x: LocalDate) = x.format(short)
    fun range(a: LocalDate, b: LocalDate) = if (a.year == b.year) "${a.format(short)} – ${b.format(d)}" else "${a.format(d)} – ${b.format(d)}"
    fun dateTime(millis: Long) = Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).format(dt)
    fun inr(v: Double?) = if (v == null) "₹ —" else AmountWords.inr(v)
    fun amountInput(v: Double?) = when { v == null -> ""; v == Math.floor(v) -> v.toLong().toString(); else -> "%.2f".format(Locale.ENGLISH, v) }
}

/** Title of a home tab. */
@Composable
fun PageTitle(title: String, sub: String? = null) {
    Column(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Heading above a list. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        trailing()
    }
}

/** A white card with one topic. [icon] and [subtitle] make long forms easy to scan. */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier, title: String? = null, icon: ImageVector? = null, subtitle: String? = null,
    shape: Shape = MaterialTheme.shapes.large, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) { IconBadge(icon, 36.dp); Spacer(Modifier.width(12.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    trailing()
                }
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.card, contentColor = MaterialTheme.colorScheme.onSurface)
    if (onClick != null) Card(onClick, modifier.fillMaxWidth(), shape = shape, colors = colors) { body() }
    else Card(modifier.fillMaxWidth(), shape = shape, colors = colors) { body() }
}

/** [SectionCard] for a form: its fields are evenly spaced. */
@Composable
fun FormSection(title: String, icon: ImageVector, subtitle: String? = null, trailing: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) =
    SectionCard(title = title, icon = icon, subtitle = subtitle, trailing = trailing) { Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }

/** The strong block that carries the screen's main amount. */
@Composable
fun HeroCard(label: String, amount: String, modifier: Modifier = Modifier, above: String? = null, content: @Composable ColumnScope.() -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    Card(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = cs.hero, contentColor = cs.onHero)) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            if (above != null) { Text(above, style = MaterialTheme.typography.bodyMedium, color = cs.onHeroMuted); Spacer(Modifier.height(12.dp)) }
            Text(label, style = MaterialTheme.typography.labelLarge, color = cs.onHeroMuted)
            Text(amount, style = MaterialTheme.typography.displaySmall, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 36.sp))
            content()
        }
    }
}

/** One smaller figure inside a [HeroCard]. */
@Composable
fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) = Column(modifier) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onHeroMuted, maxLines = 1)
    Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun IconBadge(icon: ImageVector, size: Dp = 40.dp, container: Color = MaterialTheme.colorScheme.primaryContainer, tint: Color = MaterialTheme.colorScheme.onPrimaryContainer) {
    Box(Modifier.size(size).background(container, RoundedCornerShape(size * 0.32f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.55f)) }
}

/** Rows of one list read as one group: round at its ends, almost square inside (Material 3 segmented list). */
fun groupShape(index: Int, count: Int): Shape {
    val top = if (index == 0) 20.dp else 6.dp; val bottom = if (index == count - 1) 20.dp else 6.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

/** A list item followed by the normal gap, for lists whose rows are grouped only 2 dp apart. */
fun LazyListScope.block(key: Any? = null, content: @Composable () -> Unit) = item(key) { Box(Modifier.padding(bottom = 10.dp)) { content() } }
val GroupGap = 2.dp

/** An icon, a title, a line of detail and an arrow: settings, files and other places that open something. */
@Composable
fun LinkRow(icon: ImageVector, title: String, subtitle: String? = null, trailing: @Composable () -> Unit = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp)); trailing()
    }
}

/** Work in progress: the wavy Material 3 bar, or the plain one with Reduce motion on. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BusyBar(modifier: Modifier = Modifier, progress: Float? = null) {
    val m = modifier.fillMaxWidth()
    when {
        LocalReduceMotion.current -> if (progress == null) LinearProgressIndicator(m) else LinearProgressIndicator({ progress }, m)
        progress == null -> LinearWavyProgressIndicator(m)
        else -> LinearWavyProgressIndicator({ progress }, m)
    }
}

@Composable
fun StatusChip(status: ClaimStatus) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when (status) {
        ClaimStatus.DRAFT -> cs.surfaceVariant to cs.onSurfaceVariant
        ClaimStatus.SUBMITTED -> cs.primaryContainer to cs.onPrimaryContainer
        ClaimStatus.APPROVED -> cs.tertiaryContainer to cs.onTertiaryContainer
        ClaimStatus.PAID -> cs.successContainer to cs.onSuccessContainer
        ClaimStatus.REJECTED -> cs.errorContainer to cs.onErrorContainer
    }
    Pill(status.label, bg, fg)
}

@Composable
fun Pill(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Box(modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: @Composable (() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconBadge(icon, 80.dp)
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(20.dp)); action() }
    }
}

@Composable
fun KeyValue(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(120.dp))
        Text(value.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, value: LocalDate?, onChange: (LocalDate) -> Unit, modifier: Modifier = Modifier, isError: Boolean = false, supporting: String? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value = value?.let { Fmt.date(it) } ?: "", onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = { Icon(Icons.Outlined.CalendarMonth, null) }, isError = isError, singleLine = true,
            supportingText = supporting?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth(),
        )
        // The tap layer carries the field's name and value, so a screen reader says e.g. "Bill date, 25 Mar 2026, change".
        Box(Modifier.matchParentSize().clickable(onClickLabel = "Change") { open = true }
            .semantics { contentDescription = "$label, ${value?.let { Fmt.date(it) } ?: "not set"}"; role = androidx.compose.ui.semantics.Role.Button })
    }
    if (open) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (value ?: LocalDate.now()).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

/** Parses user money input ("1,250.50", "₹ 300") — returns null if invalid. */
fun parseMoney(s: String): Double? = s.replace(",", "").replace("₹", "").trim().toDoubleOrNull()?.takeIf { it >= 0 && it < 100_000_000 }

@Composable
fun MoneyField(label: String, text: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, isError: Boolean = false, supporting: String? = null, prefix: String = "₹ ") {
    OutlinedTextField(
        value = text, onValueChange = { v -> if (v.length <= 14 && v.all { it.isDigit() || it == '.' || it == ',' }) onChange(v) },
        label = { Text(label) }, prefix = { Text(prefix) }, singleLine = true, isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        supportingText = supporting?.let { { Text(it) } }, modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun rememberToggle(initial: Boolean = false) = remember { mutableStateOf(initial) }

val ColumnSpacing = Arrangement.spacedBy(12.dp)

/** Runs an activity launch (picker, document saver…) without crashing if the phone lacks that system app. */
fun safeLaunch(context: android.content.Context, block: () -> Unit) {
    try { block() } catch (e: RuntimeException) {
        android.widget.Toast.makeText(context, "No app available on this phone for this action.", android.widget.Toast.LENGTH_LONG).show()
    }
}
