package com.thapp.gamebooster.privileged.command

/** Legacy text must become a validated member of the sealed model. */
object CommandExecutionPolicy {
    fun identify(text: String): SystemCommand? = CommandParser.parse(text)
}
