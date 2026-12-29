package com.capsopasme.scanner.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.capsopasme.scanner.core.model.Folder
import com.capsopasme.scanner.core.model.Tag
import com.capsopasme.scanner.core.ui.R as UiR

@Composable
internal fun Menu(description: String, items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton({ isOpen = true }) {
            Icon(painterResource(UiR.drawable.ic_more_vert), description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }) { items { isOpen = false } }
    }
}

@Composable
internal fun MenuItem(text: Int, icon: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(text)) },
        leadingIcon = { Icon(painterResource(icon), contentDescription = null) },
        onClick = onClick,
    )
}

@Suppress("UnusedReceiverParameter") // Only makes sense next to each other, in a button.
@Composable
internal fun RowScope.ButtonLabel(icon: Int, text: String) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** "Taxes · #2026 #receipt", or null for a document that is in no folder and has no tags. */
internal fun labelLine(folder: Folder?, tags: List<Tag>): String? =
    listOfNotNull(folder?.name, tags.inReadingOrder().joinToString(" ") { "#${it.name}" }.ifEmpty { null })
        .joinToString(" · ").ifEmpty { null }
