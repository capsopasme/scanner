package com.capsopasme.scanner.core.ui

import androidx.annotation.StringRes
import com.capsopasme.scanner.core.model.PageFilter

/** What a filter is called wherever it can be chosen. */
@get:StringRes
val PageFilter.label: Int
    get() = when (this) {
        PageFilter.Original -> R.string.filter_original
        PageFilter.Magic -> R.string.filter_magic
        PageFilter.NoShadow -> R.string.filter_no_shadow
        PageFilter.Grayscale -> R.string.filter_grayscale
        PageFilter.BlackWhite -> R.string.filter_black_white
    }
