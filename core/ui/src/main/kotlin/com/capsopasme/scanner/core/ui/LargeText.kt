package com.capsopasme.scanner.core.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * One line of text for a place of a fixed size, such as a button. Where it does not fit, which happens when
 * the user has chosen large text, it becomes a little smaller. That is easier to read than half a word.
 */
@Composable
fun FittingText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
) {
    // As small as small print gets at the usual setting, whatever the user has chosen.
    val smallest = with(LocalDensity.current) { 10.dp.toSp() }
    Text(
        text, modifier, color,
        autoSize = TextAutoSize.StepBased(minOf(smallest.value, style.fontSize.value).sp, maxFontSize = style.fontSize, stepSize = .5.sp),
        textAlign = textAlign, overflow = TextOverflow.Ellipsis, maxLines = 1, style = style,
    )
}

/** Whether the user has chosen text so large that things need to be arranged in another way. */
val isTextLarge: Boolean
    @Composable get() = LocalDensity.current.fontScale > MAX_BAR_SCALE

/**
 * For rows of buttons below a picture, where all of them have to be in reach. Their text grows with the
 * user's setting, but only up to a point, just like that of the system's own bars.
 */
@Composable
fun LimitedTextScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, MAX_BAR_SCALE)), content)
}

private const val MAX_BAR_SCALE = 1.3f
