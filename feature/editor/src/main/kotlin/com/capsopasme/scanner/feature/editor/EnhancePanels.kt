package com.capsopasme.scanner.feature.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.model.PageEdit
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.PageLook
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.label
import com.capsopasme.scanner.core.vision.PreviewImage
import kotlin.math.abs
import kotlin.math.roundToInt

/** The page itself in every filter, side by side. */
@Composable
internal fun FilterPanel(
    selected: PageFilter,
    quarterTurns: Int,
    samples: Map<PageFilter, PreviewImage>,
    enabled: Boolean,
    onSelect: (PageFilter) -> Unit,
) {
    // All five fit side by side on a phone, so that none is overlooked.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp).selectableGroup(),
        horizontalArrangement = Arrangement.Center,
    ) {
        for (filter in PageFilter.entries) {
            val isSelected = filter == selected
            val colors = MaterialTheme.colorScheme
            Column(
                Modifier.weight(1f, fill = false).widthIn(max = 88.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .selectable(isSelected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(filter) })
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.padding(horizontal = 4.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh)
                        .then(if (isSelected) Modifier.border(2.dp, colors.primary, RoundedCornerShape(10.dp)) else Modifier)
                        .padding(if (isSelected) 4.dp else 0.dp).clip(RoundedCornerShape(if (isSelected) 6.dp else 10.dp)),
                ) {
                    samples[filter]?.let { sample ->
                        Image(
                            remember(sample) { sample.bitmap.asImageBitmap() },
                            contentDescription = null,
                            Modifier.fillMaxSize().rotate(quarterTurns * 90f),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                Text(
                    stringResource(filter.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) colors.primary else colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun AdjustPanel(look: PageLook, enabled: Boolean, actions: EnhanceActions) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        val range = PageLook.Range.first.toFloat()..PageLook.Range.last.toFloat()
        ValueSlider(
            stringResource(R.string.enhance_brightness), look.brightness.toFloat(), range, signed(look.brightness), enabled,
        ) { actions.onBrightness(it.roundToInt()) }
        if (look.filter == PageFilter.BlackWhite) {
            // With only black and white there is no contrast to change.
            Text(
                stringResource(R.string.enhance_bw_hint),
                Modifier.fillMaxWidth().padding(vertical = 14.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else {
            ValueSlider(
                stringResource(R.string.enhance_contrast), look.contrast.toFloat(), range, signed(look.contrast), enabled,
            ) { actions.onContrast(it.roundToInt()) }
        }
        TextButton(
            actions.onReset,
            Modifier.align(Alignment.CenterHorizontally),
            enabled = enabled && look != PageLook(look.filter),
        ) { Text(stringResource(R.string.enhance_reset)) }
    }
}

@Composable
internal fun RotatePanel(tilt: Float, work: EnhanceUiState.Work, enabled: Boolean, actions: EnhanceActions) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        ValueSlider(
            stringResource(R.string.enhance_tilt), tilt, -PageEdit.MAX_TILT..PageEdit.MAX_TILT,
            stringResource(R.string.enhance_tilt_value, if (abs(tilt) < .05f) 0f else tilt), enabled,
            // Sticks to level, which is hard to hit with a finger.
        ) { actions.onTilt(if (abs(it) < .25f) 0f else (it * 10).roundToInt() / 10f) }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TurnButton(UiR.drawable.ic_rotate_left, R.string.enhance_turn_left, enabled) { actions.onTurn(false) }
            Spacer(Modifier.width(12.dp))
            TurnButton(UiR.drawable.ic_rotate_right, R.string.enhance_turn_right, enabled) { actions.onTurn(true) }
            Spacer(Modifier.weight(1f))
            if (work == EnhanceUiState.Work.Straightening) {
                CircularProgressIndicator(Modifier.size(20.dp), trackColor = Color.Transparent, strokeWidth = 2.dp)
            }
            TextButton(actions.onStraighten, enabled = enabled) {
                Text(stringResource(R.string.enhance_tilt_auto))
            }
        }
    }
}

@Composable
private fun TurnButton(icon: Int, text: Int, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(onClick, Modifier.size(52.dp), enabled = enabled) {
        Icon(painterResource(icon), stringResource(text))
    }
}

@Composable
private fun ValueSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: String,
    enabled: Boolean,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            Modifier.width(80.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val state = remember(range) { SliderState(value, trackRange = range) }
        state.value = value
        Slider(
            state,
            onChange,
            Modifier.weight(1f).semantics {
                contentDescription = label
                stateDescription = text
            },
            enabled = enabled,
            // Filled from the middle, which is where nothing is changed.
            track = { SliderDefaults.CenteredTrack(it, enabled = enabled) },
        )
        Text(
            text,
            Modifier.width(48.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

private fun signed(value: Int): String = if (value > 0) "+$value" else "$value"
