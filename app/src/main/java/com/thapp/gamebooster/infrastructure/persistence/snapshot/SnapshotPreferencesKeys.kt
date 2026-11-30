package com.thapp.gamebooster.infrastructure.persistence.snapshot

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

object SnapshotPreferencesKeys {
    val HAS_SNAPSHOT = booleanPreferencesKey("has_snapshot")
    val ID = stringPreferencesKey("snapshot_id")
    val CREATED_AT = longPreferencesKey("created_at")
    val TARGET_PKG = stringPreferencesKey("target_package")
    val DND_FILTER = intPreferencesKey("dnd_filter")
    val DNS_MODE = stringPreferencesKey("dns_mode")
    val DNS_SPECIFIER = stringPreferencesKey("dns_specifier")
    val PHYSICAL_RES = stringPreferencesKey("physical_res")
    val OVERRIDE_RES = stringPreferencesKey("override_res")
    val RESTRICTED_UIDS = stringPreferencesKey("restricted_uids")
    val ROLLBACK_COMMANDS = stringPreferencesKey("rollback_commands")
}
