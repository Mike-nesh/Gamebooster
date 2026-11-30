package com.thapp.gamebooster.ui.profiles

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
@Suppress("FunctionNaming")
fun ProfilesRoute(
    onNavigateToBoost: () -> Unit,
    viewModel: ProfilesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ProfilesScreen(state, viewModel::onIntent, onNavigateToBoost)
}
