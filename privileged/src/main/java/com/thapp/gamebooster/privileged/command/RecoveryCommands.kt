package com.thapp.gamebooster.privileged.command

import com.thapp.gamebooster.engines.session.TuningEntry
import com.thapp.gamebooster.session.snapshot.RestoreCommandSpec

/** Call only after the persisted entry and its current value have been checked. */
object RecoveryCommands {
    fun entry(entry: TuningEntry): SystemCommand = SystemCommand.RestoreValue(
        SettingValue.of(SettingKey.of(entry.key), entry.before))
    fun legacy(text: String): SystemCommand? = runCatching {
        requireNotNull(RestoreCommandSpec.parse(text))
        when {
            text.startsWith("wm size ") -> SystemCommand.RestoreDisplay(false, text.removePrefix("wm size "))
            text.startsWith("wm density ") -> SystemCommand.RestoreDisplay(true, text.removePrefix("wm density "))
            else -> CommandParser.parse(text)
        }
    }.getOrNull()
}
