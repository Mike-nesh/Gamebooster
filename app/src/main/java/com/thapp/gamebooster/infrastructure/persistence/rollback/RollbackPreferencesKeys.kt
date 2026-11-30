package com.thapp.gamebooster.infrastructure.persistence.rollback

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

object RollbackPreferencesKeys {
    val JOURNAL = stringPreferencesKey("pending_journal_v1")
    val PENDING = booleanPreferencesKey("pending")
    val LABEL = stringPreferencesKey("label")
    val RESTORE_COMMAND = stringPreferencesKey("restore_command")
    val RECORDED_AT = stringPreferencesKey("recorded_at")
}
