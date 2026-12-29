package com.capsopasme.scanner.core.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Opens the system share sheet. */
object ShareIntents {
    /** For files made by [DocumentExporter]. */
    fun files(context: Context, files: List<File>, mimeType: String): Intent {
        val uris = files.map { FileProvider.getUriForFile(context, "${context.packageName}.exports", it) }
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
            .setType(mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size == 1) send.putExtra(Intent.EXTRA_STREAM, uris.single()) else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        // The share sheet reads the preview, and passes on the permission, from the clip data.
        send.clipData = ClipData.newUri(context.contentResolver, files.first().name, uris.first())
            .apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return Intent.createChooser(send, null)
    }

    fun text(text: String): Intent =
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
}
