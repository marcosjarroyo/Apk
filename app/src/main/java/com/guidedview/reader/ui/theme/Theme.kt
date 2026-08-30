package com.guidedview.reader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Pure black/white/gray palette -- e-ink (especially color e-ink like the
// BigMe B6's Kaleido-style panel) renders warm off-whites and saturated
// accent colors poorly, and dark backgrounds cause ghosting on refresh.
// See README.txt "Why the theme is pure black and white".
private val Ink = Color(0xFF000000)
private val Paper = Color(0xFFFFFFFF)
private val GutterGray = Color(0xFFCCCCCC)
private val DimGray = Color(0xFF555555)

private val EinkColorScheme = lightColorScheme(
    primary = Ink,
    onPrimary = Paper,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    secondary = DimGray,
    outline = GutterGray
)

@Composable
fun GuidedViewReaderTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EinkColorScheme,
        content = content
    )
}
