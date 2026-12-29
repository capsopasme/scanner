package com.capsopasme.scanner.feature.library

import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.capsopasme.scanner.core.data.Excerpt
import com.capsopasme.scanner.core.model.DocumentSummary
import com.capsopasme.scanner.core.ui.isTextLarge
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.drawPageOutline

@Composable
internal fun DocumentCard(
    document: DocumentSummary,
    query: String,
    excerpt: Excerpt?,
    isSelecting: Boolean,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.clip(MaterialTheme.shapes.medium)
            .combinedClickable(
                onLongClickLabel = stringResource(R.string.select),
                onLongClick = onToggle,
                onClick = if (isSelecting) onToggle else onOpen,
            )
            .semantics { if (isSelecting) selected = isSelected },
    ) {
        // The page lies on a tinted tile at its own proportions, the way it would on a desk.
        val tile by animateColorAsState(if (isSelected) scheme.primaryContainer else scheme.surfaceContainer, label = "tile")
        Box(
            Modifier.fillMaxWidth().aspectRatio(.82f)
                .background(tile, MaterialTheme.shapes.medium)
                .then(if (isSelected) Modifier.border(2.dp, scheme.primary, MaterialTheme.shapes.medium) else Modifier),
        ) {
            AsyncImage(
                model = document.cover,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.align(Alignment.Center).padding(16.dp)
                    .dropShadow(RectangleShape, Shadow(radius = 10.dp, color = Color.Black, alpha = .16f)),
            )
            if (isSelecting) SelectionMark(isSelected, Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
        Spacer(Modifier.height(10.dp))
        val lines = if (isTextLarge) 2 else 1
        Text(
            highlighted(document.title, query),
            style = MaterialTheme.typography.titleSmall,
            color = scheme.onBackground,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Text(
            stringResource(
                R.string.library_meta,
                pluralStringResource(R.plurals.library_pages, document.pageCount, document.pageCount),
                relativeDay(document),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        if (excerpt != null) {
            Text(
                highlighted(stringResource(R.string.library_excerpt, excerpt.pageNumber, excerpt.text), query),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
        labelLine(document.folder, document.tags)?.let {
            Text(
                highlighted(it, query),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.primary,
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SelectionMark(isSelected: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val mark = modifier.size(24.dp)
    if (isSelected) {
        Box(mark.background(scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(UiR.drawable.ic_check), contentDescription = null, Modifier.size(18.dp), tint = scheme.onPrimary)
        }
    } else {
        Box(mark.background(scheme.surface.copy(alpha = .8f), CircleShape).border(2.dp, scheme.outline, CircleShape))
    }
}

@Composable
private fun highlighted(text: String, query: String) = buildAnnotatedString {
    append(text)
    val style = SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer)
    for (part in highlights(text, query)) addStyle(style, part.first, part.last + 1)
}

/** "14:30" today, and the date before that. */
@Composable
private fun relativeDay(document: DocumentSummary): String {
    val context = LocalContext.current
    val time = document.updatedAt.toEpochMilli()
    return remember(context, time) {
        val style = if (DateUtils.isToday(time)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        DateUtils.formatDateTime(context, time, style)
    }
}

@Composable
internal fun EmptyLibrary(modifier: Modifier) {
    val outline = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(width = 132.dp, height = 148.dp)) {
            // A sheet seen at an angle, marked the way the camera marks it.
            val corners = listOf(Offset(.16f, .05f), Offset(.9f, .13f), Offset(.99f, .93f), Offset(.02f, .97f))
                .map { Offset(it.x * size.width, it.y * size.height) }
            fun at(u: Float, v: Float): Offset {
                val top = corners[0] + (corners[1] - corners[0]) * u
                val bottom = corners[3] + (corners[2] - corners[3]) * u
                return top + (bottom - top) * v
            }
            for ((row, length) in listOf(.44f, .8f, .8f, .62f).withIndex()) {
                val v = .26f + row * .16f
                drawLine(ink, at(.16f, v), at(.04f + length, v), 5.dp.toPx(), StrokeCap.Round)
            }
            drawPageOutline(corners, outline, line = 2.dp, bracket = 4.5.dp, reach = .2f)
        }
        Spacer(Modifier.height(28.dp))
        Text(
            stringResource(R.string.library_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.library_empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
    }
}
