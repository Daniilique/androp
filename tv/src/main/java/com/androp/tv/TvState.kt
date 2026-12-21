package com.androp.tv

import kotlinx.coroutines.flow.MutableStateFlow

/** Live state shared between the receiver service and the UI. */
object TvState {
    data class Transfer(val name: String, val received: Long, val total: Long)

    /** Port the server listens on, or -1 while it is not running. */
    val port = MutableStateFlow(-1)

    /** The upload in progress, if any. */
    val transfer = MutableStateFlow<Transfer?>(null)
}
