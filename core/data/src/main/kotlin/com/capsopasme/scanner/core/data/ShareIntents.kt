package com.capsopasme.scanner.core.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Opens the system share sheet for a file made by [DocumentExporter]. */
object ShareIntents {
    private const val PDF = "application/pdf"

    fun pdf(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(PDF)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet reads the preview, and passes on the permission, from the clip data.
        send.clipData = ClipData.newUri(context.contentResolver, file.name, uri)
        return Intent.createChooser(send, null)
    }
}
