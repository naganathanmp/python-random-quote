package com.tareimbursement.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG 2.2 AA: text must stand out from its background by at least 4.5:1, in every accent, light and dark. */
class ContrastTest {
    private fun ratio(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun pairs(c: ColorScheme) = listOf(
        "text on page" to (c.onSurface to c.surface), "text on card" to (c.onSurface to c.card),
        "quiet text on page" to (c.onSurfaceVariant to c.surface), "quiet text on card" to (c.onSurfaceVariant to c.card),
        "quiet text on grey pill" to (c.onSurfaceVariant to c.surfaceVariant), "quiet text on bottom bar" to (c.onSurfaceVariant to c.surfaceContainer),
        "accent on page" to (c.primary to c.surface), "accent on card" to (c.primary to c.card), "accent on bottom bar" to (c.primary to c.surfaceContainer),
        "button" to (c.onPrimary to c.primary), "tonal button" to (c.onSecondaryContainer to c.secondaryContainer), "accent tint" to (c.onPrimaryContainer to c.primaryContainer),
        "hero" to (c.onHero to c.hero), "hero label" to (c.onHeroMuted to c.hero),
        "green on card" to (c.success to c.card), "green on page" to (c.success to c.surface), "green tint" to (c.onSuccessContainer to c.successContainer),
        "amber on card" to (c.tertiary to c.card), "amber on page" to (c.tertiary to c.surface), "amber tint" to (c.onTertiaryContainer to c.tertiaryContainer),
        "error on card" to (c.error to c.card), "error on page" to (c.error to c.surface), "error tint" to (c.onErrorContainer to c.errorContainer),
    )

    @Test fun everyAccentIsReadableInLightAndDark() {
        val weak = Accent.entries.flatMap { a ->
            listOf("light" to lightScheme(a), "dark" to darkScheme(a)).flatMap { (mode, scheme) ->
                pairs(scheme).mapNotNull { (name, p) -> ratio(p.first, p.second).takeIf { it < 4.5f }?.let { "$a $mode $name: %.2f".format(it) } }
            }
        }
        assertTrue(weak.joinToString("\n"), weak.isEmpty())
    }
}
