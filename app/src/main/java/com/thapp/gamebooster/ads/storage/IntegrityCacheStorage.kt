package com.thapp.gamebooster.ads.storage

import com.thapp.gamebooster.R

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.thapp.gamebooster.ads.security.AppTamperReport
import com.thapp.gamebooster.ads.security.IntegrityVerdict
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

private val Context.integrityCacheDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "gb_integrity_lazy_cache",
)

@Singleton
class IntegrityCacheStorage @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    suspend fun readValidCache(
        nowMillis: Long,
        ttlMillis: Long = DEFAULT_CACHE_TTL_MILLIS,
    ): AppTamperReport? {
        return runCatching {
            val prefs = context.integrityCacheDataStore.data.first()
            val evaluatedAt = prefs[KEY_EVALUATED_AT] ?: return null
            if (nowMillis - evaluatedAt > ttlMillis || nowMillis < evaluatedAt) {
                return null
            }

            val verdictRaw = prefs[KEY_VERDICT] ?: return null
            val verdict = IntegrityVerdict.entries.firstOrNull { it.name == verdictRaw }
                ?: IntegrityVerdict.UNKNOWN

            val sigValid = prefs[KEY_SIG_VALID] ?: false
            val installerTrusted = prefs[KEY_INSTALLER_TRUSTED] ?: true
            val basicMet = prefs[KEY_BASIC_MET] ?: false
            val clockTrusted = prefs[KEY_CLOCK_TRUSTED] ?: false
            val clockTampered = prefs[KEY_CLOCK_TAMPERED]
            val hostsClean = prefs[KEY_HOSTS_CLEAN]
            val blockedDomains = prefs[KEY_BLOCKED_DOMAINS]
                .orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotBlank() }
            val debuggerDetected = prefs[KEY_DEBUGGER_DETECTED]
            val summary = prefs[KEY_SUMMARY].orEmpty()

            AppTamperReport(
                verdict = verdict,
                isUntampered = sigValid && basicMet && clockTampered == false,
                canGrantVipReward = verdict == IntegrityVerdict.OK,
                isSignatureValid = sigValid,
                isInstallerTrusted = installerTrusted,
                isBasicIntegrityMet = basicMet,
                isClockTrusted = clockTrusted,
                isClockTampered = clockTampered,
                isHostsClean = hostsClean,
                blockedHostsDomains = blockedDomains,
                debuggerOrFridaDetected = debuggerDetected,
                evaluatedAtMillis = evaluatedAt,
                summary = summary.ifBlank { context.getString(R.string
                    .storage_message_state_restored_from_the_24_hour_integrity_cache_47) },
            )
        }.getOrNull()
    }

    suspend fun writeCache(report: AppTamperReport) {
        runCatching {
            context.integrityCacheDataStore.edit { prefs ->
                prefs[KEY_EVALUATED_AT] = report.evaluatedAtMillis
                prefs[KEY_VERDICT] = report.verdict.name
                prefs[KEY_SIG_VALID] = report.isSignatureValid
                prefs[KEY_INSTALLER_TRUSTED] = report.isInstallerTrusted
                prefs[KEY_BASIC_MET] = report.isBasicIntegrityMet
                prefs[KEY_CLOCK_TRUSTED] = report.isClockTrusted
                report.isClockTampered?.let { prefs[KEY_CLOCK_TAMPERED] = it } ?: prefs.remove(KEY_CLOCK_TAMPERED)
                report.isHostsClean?.let { prefs[KEY_HOSTS_CLEAN] = it } ?: prefs.remove(KEY_HOSTS_CLEAN)
                prefs[KEY_BLOCKED_DOMAINS] = report.blockedHostsDomains.joinToString(",")
                report.debuggerOrFridaDetected?.let { prefs[KEY_DEBUGGER_DETECTED] = it } ?: prefs.remove(
                    KEY_DEBUGGER_DETECTED)
                prefs[KEY_SUMMARY] = report.summary
            }
        }
    }

    suspend fun clear() {
        runCatching {
            context.integrityCacheDataStore.edit { it.clear() }
        }
    }

    companion object {
        const val DEFAULT_CACHE_TTL_MILLIS = 24L * 60L * 60L * 1000L

        private val KEY_EVALUATED_AT = longPreferencesKey("evaluated_at_millis")
        private val KEY_VERDICT = stringPreferencesKey("integrity_verdict")
        private val KEY_SIG_VALID = booleanPreferencesKey("sig_valid")
        private val KEY_INSTALLER_TRUSTED = booleanPreferencesKey("installer_trusted")
        private val KEY_BASIC_MET = booleanPreferencesKey("basic_integrity_met")
        private val KEY_CLOCK_TRUSTED = booleanPreferencesKey("clock_trusted")
        private val KEY_CLOCK_TAMPERED = booleanPreferencesKey("clock_tampered")
        private val KEY_HOSTS_CLEAN = booleanPreferencesKey("hosts_clean")
        private val KEY_BLOCKED_DOMAINS = stringPreferencesKey("blocked_domains_csv")
        private val KEY_DEBUGGER_DETECTED = booleanPreferencesKey("debugger_detected")
        private val KEY_SUMMARY = stringPreferencesKey("summary")
    }
}
