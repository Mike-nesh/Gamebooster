package com.thapp.gamebooster

import android.app.Application
import com.thapp.gamebooster.ads.network.TemporaryDnsForAds
import com.thapp.gamebooster.session.profile.GameProfileRepository
import com.thapp.gamebooster.ui.profiles.ActiveProfileBus
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@HiltAndroidApp
class GameBoosterApp : Application() {
    @Inject lateinit var profileRepository: GameProfileRepository
    @Inject lateinit var temporaryDnsForAds: TemporaryDnsForAds
    @Inject lateinit var snapshotManager: com.thapp.gamebooster.session.snapshot.SnapshotManager
    @Inject lateinit var privilegedExecutor: com.thapp.gamebooster.privileged.PrivilegedExecutor
    @Inject lateinit var coordinator: com.thapp.gamebooster.session.SessionCoordinator
    private val recoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ActiveProfileBus.initialize(profileRepository)
        
        recoveryScope.launch {
            try {
                coordinator.recoverOnStartup()
            } catch (error: Exception) {
                android.util.Log.e("GameBoosterRecovery", "Recuperación pendiente; se conserva el registro", error)
            }
            // Preserve the legacy database until an explicit, verified migration exists.
        }
    }
}
