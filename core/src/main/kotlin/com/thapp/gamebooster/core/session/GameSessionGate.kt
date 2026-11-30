package com.thapp.gamebooster.core.session

/** Read-only live view. Ending sessions are not idle; callers must recheck before presenting ads. */
fun interface GameSessionGate {
    fun isSessionIdle(): Boolean
}
