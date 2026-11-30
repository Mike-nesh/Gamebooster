package com.thapp.gamebooster.ui.profiles

import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.core.mvi.MviViewModel
import com.thapp.gamebooster.session.profile.GameProfile
import com.thapp.gamebooster.session.profile.GameProfileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@HiltViewModel
class ProfilesViewModel @Inject constructor(
    @param:dagger.hilt.android.qualifiers.ApplicationContext internal val context: android.content.Context,
    internal val profileRepository: GameProfileRepository,
) : MviViewModel<ProfilesContract.State, ProfilesContract.Intent, ProfilesContract.Effect>(
    initialState = ProfilesContract.State(
        selectedProfile = ActiveProfileBus.selectedProfile.value,
        packageNameInput = ActiveProfileBus.selectedProfile.value.packageName,
        displayNameInput = ActiveProfileBus.selectedProfile.value.displayName,
    ),
) {

    internal val edits = Channel<ProfilesContract.Intent>(Channel.UNLIMITED)

    init {
        setState { copy(storageError = profileRepository.storageError()) }
        viewModelScope.launch(Dispatchers.IO) {
            for (intent in edits) handleIntent(intent)
        }
        viewModelScope.launch {
            ActiveProfileBus.selectedProfile.collectLatest { profile ->
                if (profile.packageName != currentState.selectedProfile.packageName ||
                    profile.displayName != currentState.selectedProfile.displayName
                ) {
                    setState {
                        copy(
                            selectedProfile = profile,
                            packageNameInput = profile.packageName,
                            displayNameInput = profile.displayName,
                        )
                    }
                } else {
                    setState { copy(selectedProfile = profile) }
                }
            }
        }
        viewModelScope.launch {
            profileRepository.profiles.collectLatest { profiles ->
                setState {
                    copy(savedProfiles = profiles)
                }
            }
        }
    }

    override fun onIntent(intent: ProfilesContract.Intent) {
        edits.trySend(intent)
    }

    internal fun updateSelected(reducer: GameProfile.() -> GameProfile) {
        val next = currentState.selectedProfile.reducer()
        if (!persistProfile(next)) return
        setState { copy(selectedProfile = next) }
    }

    internal fun persistProfile(profile: GameProfile): Boolean {
        return when (val result = ActiveProfileBus.saveAndSelect(profile)) {
            GameProfileRepository.ProfileSaveResult.NotInitialized -> {
                setState { copy(statusMessage = context.getString(com.thapp.gamebooster.R.string.profiles_not_ready)) }
                false
            }
            is GameProfileRepository.ProfileSaveResult.Saved -> true
            is GameProfileRepository.ProfileSaveResult.Invalid -> {
                setState { copy(statusMessage = result.reason) }
                false
            }
            is GameProfileRepository.ProfileSaveResult.Failed -> {
                setState { copy(statusMessage = result.reason) }
                false
            }
        }
    }
}
