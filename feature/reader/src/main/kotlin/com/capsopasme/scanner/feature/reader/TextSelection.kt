package com.capsopasme.scanner.feature.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.text.TextRange
import java.text.BreakIterator

/** The word around or next to [position]. In Chinese, Android knows where words end. */
internal fun wordAt(text: String, position: Int): TextRange {
    if (text.isEmpty()) return TextRange.Zero
    val words = BreakIterator.getWordInstance().apply { setText(text) }
    val at = position.coerceIn(0, text.length)
    // Between two words, the one that begins here; behind the last one, the one that ends here.
    val inside = if (at < text.length && !text[at].isWhitespace()) at else maxOf(0, at - 1)
    val end = words.following(inside)
    val start = words.previous()
    return TextRange(if (start == BreakIterator.DONE) 0 else start, if (end == BreakIterator.DONE) text.length else end)
}

/** Everything from one word to the other, whichever comes first. */
internal fun TextRange.through(other: TextRange) = TextRange(minOf(min, other.min), maxOf(max, other.max))

/** This selection with one end moved to [position]. At least one character stays selected. */
internal fun TextRange.withEnd(isStart: Boolean, position: Int, length: Int): TextRange =
    if (isStart) TextRange(position.coerceIn(0, max - 1), max) else TextRange(min, position.coerceIn(min + 1, length))

/** Calls [onHold] when a finger rests on the page, and [onMove] as it goes on from there. */
internal suspend fun PointerInputScope.detectHold(onHold: (Offset) -> Boolean, onMove: (Offset) -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
    if (!onHold(held.position)) return@awaitEachGesture
    while (true) {
        // From here on, nothing else gets to see this finger: it neither zooms nor turns the page.
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.forEach { it.consume() }
        val change = event.changes.find { it.id == held.id } ?: break
        if (!change.pressed) break
        onMove(change.position)
    }
}
