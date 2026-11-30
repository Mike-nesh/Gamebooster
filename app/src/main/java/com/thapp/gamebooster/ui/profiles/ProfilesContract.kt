// RUTA EXACTA: app/src/main/java/com/thapp/gamebooster/ui/profiles/ProfilesContract.kt
package com.thapp.gamebooster.ui.profiles

import com.thapp.gamebooster.core.mvi.UiEffect
import com.thapp.gamebooster.core.mvi.UiIntent
import com.thapp.gamebooster.core.mvi.UiState
import com.thapp.gamebooster.session.profile.GameProfile
import com.thapp.gamebooster.session.profile.GameProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val DEFAULT_PROFILE_PACKAGE_NAME = "com.thapp.gamebooster.default"

fun createDefaultGameProfile(
    packageName: String = DEFAULT_PROFILE_PACKAGE_NAME,
    displayName: String = "",
): GameProfile = GameProfile(
    packageName = packageName,
    displayName = displayName,
    targetFps = null,
    preferredRefreshRateHz = null,
    preferredResolution = null,
    thermalMode = GameProfile.ThermalMode.BALANCED,
    preferredDns = null,
    doNotDisturbEnabled = false,
)

object ActiveProfileBus {
    private var repository: GameProfileRepository? = null

    @Synchronized
    fun initialize(store: GameProfileRepository) {
        repository = store
        val loaded = store.allProfiles().associateBy { it.packageName }
        mutableSavedMap.value = loaded
        mutableSelected.value = store.selectedProfile() ?: createDefaultGameProfile(displayName = store
            .defaultProfileName)
    }

    private val mutableSelected = MutableStateFlow(createDefaultGameProfile())
    val selectedProfile: StateFlow<GameProfile> = mutableSelected.asStateFlow()

    private val mutableSavedMap = MutableStateFlow<Map<String, GameProfile>>(
        mapOf(DEFAULT_PROFILE_PACKAGE_NAME to mutableSelected.value),
    )
    val savedProfiles: StateFlow<Map<String, GameProfile>> = mutableSavedMap.asStateFlow()

    @Synchronized
    fun updateSelected(profile: GameProfile) {
        mutableSelected.value = profile
        mutableSavedMap.value = mutableSavedMap.value.toMutableMap().apply {
            put(profile.packageName, profile)
        }
    }

    @Synchronized
    fun selectPackage(packageName: String, displayName: String): GameProfileRepository.ProfileSaveResult {
        val existing = repository?.getProfile(packageName) ?: mutableSavedMap.value[packageName]
        ?: createDefaultGameProfile(packageName = packageName, displayName = displayName)
        return saveAndSelect(existing)
    }

    /** Serialize persistence and publication with selection from the Games screen. */
    @Synchronized
    fun saveAndSelect(profile: GameProfile): GameProfileRepository.ProfileSaveResult {
        val result = repository?.saveProfile(profile)
            ?: GameProfileRepository.ProfileSaveResult.NotInitialized
        if (result is GameProfileRepository.ProfileSaveResult.Saved) {
            updateSelected(result.profile)
        }
        return result
    }
}

object ProfilesContract {

    data class State(
        val selectedProfile: GameProfile = createDefaultGameProfile(),
        val savedProfiles: List<GameProfile> = emptyList(),
        val packageNameInput: String = DEFAULT_PROFILE_PACKAGE_NAME,
        val displayNameInput: String = selectedProfile.displayName,
        val statusMessage: String? = null,
        val storageError: String? = null,
        val showRecoveryConfirmation: Boolean = false,
    ) : UiState

    sealed interface Intent : UiIntent {
        data class UpdatePackageInput(val packageName: String) : Intent
        data class UpdateDisplayNameInput(val displayName: String) : Intent
        data class ApplyCompetitivePreset(val maxHz: Float) : Intent
        data object ApplyBatterySaverPreset : Intent
        data class SetTargetFps(val fps: Int?) : Intent
        data class SetPreferredRefreshRate(val hz: Float?) : Intent
        data class SetGameMode(val mode: GameProfile.GameMode) : Intent
        data class SetResolutionScale(val scalePercent: Int?) : Intent
        data class ToggleDnd(val enabled: Boolean) : Intent
        data class SetPreferredDns(val dns: String?) : Intent
        data object SaveCurrentProfile : Intent
        data class SelectSavedProfile(val profile: GameProfile) : Intent
        data object ResetToDefault : Intent
        data object RequestStorageRecovery : Intent
        data object CancelStorageRecovery : Intent
        data object ConfirmStorageRecovery : Intent
    }

    sealed interface Effect : UiEffect
}
