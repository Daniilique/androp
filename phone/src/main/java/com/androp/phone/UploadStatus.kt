package com.androp.phone

import kotlinx.coroutines.flow.MutableStateFlow

/** Latest transfer status line, shown in the app while it is open. */
object UploadStatus {
    val text = MutableStateFlow("")
}
