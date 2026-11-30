package com.thapp.gamebooster.ui.games
import com.thapp.gamebooster.R

import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import com.thapp.gamebooster.ui.games.GamesViewModel.Companion.KEY_MANUAL_PACKAGES
import androidx.core.content.edit

internal fun GamesViewModel.readManualGamePackages(): Set<String> {
    return prefs.getStringSet(KEY_MANUAL_PACKAGES, emptySet())
        .orEmpty()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .toSet()
}

internal fun GamesViewModel.saveManualGamePackages(packages: Set<String>) {
    prefs.edit { putStringSet(KEY_MANUAL_PACKAGES, packages) }
}

@android.annotation.SuppressLint("QueryPermissionsNeeded")
internal fun GamesViewModel.loadGames() {
    viewModelScope.launch(dispatcherProvider.io) {
        setState { copy(isLoading = true, statusMessage = context.getString(R.string
            .library_message_scanning_game_library_8)) }
        val pm = context.packageManager
        val manualPackages = readManualGamePackages()

        val installed = try {
            pm.getInstalledApplications(0)
        } catch (_: Exception) { emptyList() }

        val mappedApps = installed
            .asSequence()
            .filter { appInfo -> appInfo.packageName != context.packageName && pm.getLaunchIntentForPackage(
                appInfo.packageName) != null }
            .filter { appInfo ->
                (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && appInfo.category == ApplicationInfo
                            .CATEGORY_GAME) ||
                        appInfo.packageName in manualPackages
            }
            .map { appInfo ->
                val isNativeGame = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && appInfo
                    .category == ApplicationInfo.CATEGORY_GAME
                val isManual = appInfo.packageName in manualPackages
                val rawLabel = try { appInfo.loadLabel(pm).toString() } catch (_: Exception) { appInfo.packageName }
                InstalledGame(
                    packageName = appInfo.packageName,
                    label = rawLabel.ifBlank { appInfo.packageName },
                    uid = appInfo.uid,
                    isCategorizedAsGame = isNativeGame || isManual,
                    isManuallyAdded = isManual,
                    categoryLabel = when {
                        isNativeGame -> context.getString(R.string.library_message_categorized_as_game_9)
                        isManual -> context.getString(R.string.library_message_added_manually_10)
                        else -> context.getString(R.string.library_message_hidden_app_11)
                    },
                    targetSdk = appInfo.targetSdkVersion,
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()

        val existingPackages = mappedApps.map { it.packageName }.toSet()
        val extraUnlistedManual = manualPackages
            .filter { it !in existingPackages }
            .mapNotNull { pkg ->
                val info = try {
                    pm.getApplicationInfo(pkg, 0)
                } catch (_: Exception) { null } ?: return@mapNotNull null
                if (pm.getLaunchIntentForPackage(pkg) == null) return@mapNotNull null
                val label = try {
                    info.loadLabel(pm).toString()
                } catch (_: Exception) { null } ?: pkg.substringAfterLast(".")
                InstalledGame(
                    packageName = pkg,
                    label = label,
                    uid = info.uid,
                    isCategorizedAsGame = true,
                    isManuallyAdded = true,
                    categoryLabel = context.getString(R.string.library_message_hidden_package_12),
                    targetSdk = info.targetSdkVersion,
                )
            }

        val allCombined = (mappedApps + extraUnlistedManual).sortedBy { it.label.lowercase() }

        setState {
            copy(
                isLoading = false,
                hasUsageStatsPermission = usageStatsReader.hasUsageAccess(),
                allApps = allCombined,
                statusMessage = allCombined.count { it.isCategorizedAsGame }.let { count ->
                    context.resources.getQuantityString(R.plurals.library_games_ready, count, count)
                },
            )
        }
        applyFilters()
    }
}
