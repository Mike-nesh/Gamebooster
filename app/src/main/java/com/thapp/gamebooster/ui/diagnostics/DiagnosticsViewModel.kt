package com.thapp.gamebooster.ui.diagnostics

import com.thapp.gamebooster.R

import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.compat.engine.CompatibilityEngine
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.mvi.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.debounce

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    @param:dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val compatibilityEngine: CompatibilityEngine,
    private val dispatcherProvider: DispatcherProvider,
    private val invalidations: com.thapp.gamebooster.compat.engine.CompatibilityInvalidations,
) : MviViewModel<DiagnosticsUiState, DiagnosticsIntent, DiagnosticsEffect>(
    initialState = DiagnosticsUiState.Loading,
) {
    private var loadJob: kotlinx.coroutines.Job? = null

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    suspend fun observeChanges() {
        try {
            invalidations.events().debounce(500L).collect { load() }
        } finally {
            loadJob?.cancel()
        }
    }

    init {
        onIntent(DiagnosticsIntent.Load)
    }

    override fun onIntent(intent: DiagnosticsIntent) {
        when (intent) {
            DiagnosticsIntent.Load,
            DiagnosticsIntent.Retry -> load()
        }
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            setState { DiagnosticsUiState.Loading }

            try {
                val report = withContext(dispatcherProvider.io) {
                    compatibilityEngine.evaluate()
                }

                setState {
                    DiagnosticsUiState.Success(
                        deviceProfile = report.deviceProfile,
                        authorizationState = report.authorizationState,
                        oemCompatibility = report.oemCompatibility,
                        networkBackend = report.networkBackend,
                    )
                }
            } catch (cancellationException: CancellationException) {
                throw cancellationException
            } catch (throwable: Throwable) {
                setState {
                    DiagnosticsUiState.Error(
                        message = throwable.message
                            ?: context.getString(R.string.profiles_message_could_not_collect_device_diagnostics_14),
                    )
                }
            }
        }
    }
}
