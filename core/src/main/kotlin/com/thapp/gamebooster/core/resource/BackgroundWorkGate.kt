package com.thapp.gamebooster.core.resource

/** Read-only live permission for optional background work, without exposing engine state. */
fun interface BackgroundWorkGate {
    fun isBackgroundWorkAllowed(): Boolean
}
