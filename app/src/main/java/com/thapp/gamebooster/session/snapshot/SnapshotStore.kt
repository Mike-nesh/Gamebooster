package com.thapp.gamebooster.session.snapshot

import com.thapp.gamebooster.infrastructure.persistence.snapshot.SnapshotPreferencesStore
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SnapshotStore @Inject constructor(
    private val storage: SnapshotPreferencesStore,
) {
    suspend fun save(snapshot: SystemSnapshot) {
        storage.save(snapshot)
    }

    suspend fun load(): SystemSnapshot? = storage.load()

    suspend fun clear() {
        storage.clear()
    }
}
