package com.capsopasme.scanner.core.data

import android.content.Context
import android.text.format.DateFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.util.Date
import javax.inject.Inject

/** Names new documents after the moment they were made, in the user's language. */
internal fun interface DocumentTitles {
    fun next(): String
}

internal class DatedDocumentTitles @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val clock: Clock,
) : DocumentTitles {
    override fun next(): String {
        val locale = context.resources.configuration.locales[0]
        val pattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "MMMdHm" else "MMMdhm")
        return context.getString(R.string.data_document_title, DateFormat.format(pattern, Date(clock.millis())))
    }
}
