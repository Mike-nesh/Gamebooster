package com.thapp.gamebooster.engines.vpn.policy

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.AppNetRule
import com.thapp.gamebooster.core.net.VpnBlockScopePolicy
import com.thapp.gamebooster.core.net.ThrottlePreset
import com.thapp.gamebooster.engines.whitelist.NeverOptimizeList
import com.thapp.gamebooster.session.profile.GameProfileRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.networkRuleStore by preferencesDataStore(
    name = "gamebooster_network_rules_v1",
)

data class VisibleNetworkApplication(
    val packageName: String,
    val label: String,
    val systemApp: Boolean,
    val blockEligible: Boolean,
)

/**
 * Single atomic DataStore for user-selected network policy.
 *
 * Legacy gb_vpn_blocker SharedPreferences is read only on the FIRST
 * migration. A malformed persisted record is not treated as an empty allow
 * list; decoding fails, so no VPN configuration is silently relaxed.
 */
@Singleton
class AppNetPolicyRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val neverOptimize: NeverOptimizeList,
    private val gameProfiles: GameProfileRepository,
) {
    private val key = stringPreferencesKey("network_rules_json_v1")
    private val mutationRevision = AtomicLong(0)

    /** Monotonic in-process invalidation, not a persistent security token. */
    fun currentMutationRevision(): Long = mutationRevision.get()

    val rules: Flow<Map<String, AppNetRule>> =
        context.networkRuleStore.data.map { preferences ->
            preferences[key]?.let(::decode) ?: legacyRules()
        }

    suspend fun snapshot(): Map<String, AppNetRule> {
        // Persist the one-time legacy import atomically. A corrupted new
        // record is NEVER overwritten with old, potentially stale rules.
        context.networkRuleStore.edit { preferences ->
            if (preferences[key] == null) {
                preferences[key] = encode(legacyRules())
            }
        }
        return rules.first()
    }

    suspend fun setRule(rule: AppNetRule) {
        require(rule.packageName != context.packageName)
        // Critical system packages and games must never be pulled into
        // a block-only TUN by an accidentally imported policy.
        require(rule.policy != AppNetPolicy.BLOCK ||
            (!neverOptimize.isExempt(rule.packageName) &&
             gameProfiles.getProfile(rule.packageName) == null)) {
            "The protected application cannot be blocked."
        }
        context.networkRuleStore.edit { preferences ->
            val existing = preferences[key]?.let(::decode) ?: legacyRules()
            val next = existing + (rule.packageName to rule)
            require(next.size <= MAX_RULES)
            preferences[key] = encode(next)
            // Invalidate existing VPN scopes before the transaction returns.
            mutationRevision.incrementAndGet()
        }
    }

    /**
     * Restore an application's default BYPASS state by removing an explicit
     * rule, without changing any other saved package or policy. Revokes any
     * active policy scope before a new VPN can be installed.
     */
    suspend fun removeRule(packageName: String) {
        require(AppNetRule.isValidPackage(packageName) &&
            packageName != context.packageName)
        context.networkRuleStore.edit { preferences ->
            val existing = preferences[key]?.let(::decode) ?: legacyRules()
            if (packageName in existing) {
                preferences[key] = encode(existing - packageName)
                mutationRevision.incrementAndGet()
            }
        }
    }

    /**
     * Batch edit of explicit user intent. This does NOT grant transport
     * capability: only BLOCK is captured by the currently running VPN.
     * Other modes remain durable preferences until their engines pass
     * device validation.
     *
     * One DataStore edit prevents intermediate partial route updates.
     */
    suspend fun setPoliciesForPackages(
        packages: Set<String>,
        policy: AppNetPolicy,
    ) {
        require(packages.size <= MAX_RULES)
        require(packages.all { pkg ->
            AppNetRule.isValidPackage(pkg) &&
                pkg != context.packageName &&
                !neverOptimize.isExempt(pkg) &&
                gameProfiles.getProfile(pkg) == null
        })
        context.networkRuleStore.edit { preferences ->
            val previous = preferences[key]?.let(::decode) ?: legacyRules()
            val updated = previous.toMutableMap()
            for (pkg in packages) {
                val prior = previous[pkg]
                updated[pkg] = AppNetRule(
                    packageName = pkg,
                    policy = policy,
                    preset = prior?.preset ?: ThrottlePreset.KB64,
                    customBytesPerSecond = prior?.customBytesPerSecond,
                )
            }
            require(updated.size <= MAX_RULES)
            preferences[key] = encode(updated)
            mutationRevision.incrementAndGet()
        }
    }

    suspend fun setBlockedPackages(packages: Set<String>) {
        require(packages.size <= MAX_RULES)
        require(packages.all { AppNetRule.isValidPackage(it) &&
            it != context.packageName && !neverOptimize.isExempt(it) &&
            gameProfiles.getProfile(it) == null })
        context.networkRuleStore.edit { preferences ->
            val current = preferences[key]?.let(::decode) ?: legacyRules()
            val preserved = current.filterValues { it.policy != AppNetPolicy.BLOCK }
            val updated = preserved + packages.associateWith {
                AppNetRule(it, AppNetPolicy.BLOCK)
            }
            require(updated.size <= MAX_RULES)
            preferences[key] = encode(updated)
            mutationRevision.incrementAndGet()
        }
    }

    suspend fun blockedPackages(): Set<String> =
        snapshot().values.filter { it.policy == AppNetPolicy.BLOCK }
            .mapTo(linkedSetOf()) { it.packageName }

    /**
     * Android 11+ package visibility limits enumeration unless the Play
     * app has a policy-approved visibility declaration. Do not pretend
     * getInstalledApplications returns every app on every OEM.
     */
    @android.annotation.SuppressLint("QueryPermissionsNeeded")
    fun visibleInternetApplications(): List<VisibleNetworkApplication> {
        val pm = context.packageManager
        val games = gameProfiles.allProfiles().mapTo(hashSetOf()) {
            it.packageName
        }
        @Suppress("DEPRECATION")
        val apps = runCatching {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())
        return apps.asSequence()
            .filter { it.packageName != context.packageName &&
                !neverOptimize.isExempt(it.packageName) &&
                it.packageName !in games &&
                pm.checkPermission(Manifest.permission.INTERNET, it.packageName) ==
                    PackageManager.PERMISSION_GRANTED
            }
            .map { app ->
                val systemOrUpdatedSystem = app.flags and
                    (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val owners = runCatching {
                    pm.getPackagesForUid(app.uid)?.toSet()
                }.getOrNull()
                VisibleNetworkApplication(
                    packageName = app.packageName,
                    label = runCatching { app.loadLabel(pm).toString() }
                        .getOrDefault(app.packageName)
                        .ifBlank { app.packageName },
                    systemApp = systemOrUpdatedSystem,
                    blockEligible = VpnBlockScopePolicy.isEligible(
                        packageName = app.packageName,
                        uid = app.uid,
                        systemOrUpdatedSystem = systemOrUpdatedSystem,
                        internetGranted = true,
                        packagesForUid = owners,
                    ),
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    private fun legacyRules(): Map<String, AppNetRule> {
        val legacy = context.getSharedPreferences(
            "gb_vpn_blocker", Context.MODE_PRIVATE)
            .getStringSet("blocked_pkgs", emptySet())
            .orEmpty()
        return legacy.asSequence()
            .filter { AppNetRule.isValidPackage(it) &&
                it != context.packageName && !neverOptimize.isExempt(it) &&
                gameProfiles.getProfile(it) == null }
            .take(MAX_RULES)
            .associateWith { AppNetRule(it, AppNetPolicy.BLOCK) }
    }

    private fun encode(rules: Map<String, AppNetRule>): String {
        require(rules.size <= MAX_RULES)
        val array = JSONArray()
        rules.toSortedMap().values.forEach { rule ->
            array.put(JSONObject()
                .put("package", rule.packageName)
                .put("policy", rule.policy.name)
                .put("preset", rule.preset.name)
                .put("custom", rule.customBytesPerSecond ?: JSONObject.NULL))
        }
        return JSONObject().put("version", 1).put("rules", array).toString().also {
            require(it.length <= MAX_SERIALIZED_CHARS)
        }
    }

    private fun decode(raw: String): Map<String, AppNetRule> {
        require(raw.length in 2..MAX_SERIALIZED_CHARS)
        val json = JSONObject(raw)
        require(json.getInt("version") == 1)
        val data = json.getJSONArray("rules")
        require(data.length() <= MAX_RULES)
        val result = LinkedHashMap<String, AppNetRule>(data.length())
        for (i in 0 until data.length()) {
            val item = data.getJSONObject(i)
            val pkg = item.getString("package")
            val value = AppNetRule(
                packageName = pkg,
                policy = AppNetPolicy.valueOf(item.getString("policy")),
                preset = ThrottlePreset.valueOf(item.getString("preset")),
                customBytesPerSecond = if (item.isNull("custom")) null
                    else item.getInt("custom"),
            )
            require(result.put(pkg, value) == null) {
                "Duplicated network policy entry"
            }
        }
        return result
    }

    private companion object {
        const val MAX_RULES = 512
        const val MAX_SERIALIZED_CHARS = 192 * 1024
    }
}
