package com.capsopasme.scanner.core.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast

/** Puts text on the clipboard and says so. */
fun Context.copyText(text: String) {
    val message = try {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
        R.string.text_copied
    } catch (_: RuntimeException) {
        // Android hands the text over in one piece, which has to be smaller than about half a megabyte.
        R.string.text_too_long
    }
    // Since Android 13, the system shows what was copied.
    if (message == R.string.text_copied && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
