package com.thapp.gamebooster.ads.security

import com.thapp.gamebooster.R

import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import java.io.File
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext

data class HostsVerificationResult(
    val hostsReadable: Boolean,
    val adDomainsBlocked: Boolean,
    val blockedDomains: List<String>,
    val evaluatedAtMillis: Long,
    val details: String,
)

@Singleton
class HostsVerifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatcherProvider: DispatcherProvider,
) {

    @Volatile
    private var sessionCache: HostsVerificationResult? = null

    suspend fun verify(forceRefresh: Boolean = false): HostsVerificationResult =
        withContext(dispatcherProvider.io) {
            if (!forceRefresh) {
                sessionCache?.let { return@withContext it }
            }

            val computed = inspectHostsFile()
            sessionCache = computed
            computed
        }

    fun clearSessionCache() {
        sessionCache = null
    }

    private fun inspectHostsFile(): HostsVerificationResult {
        val now = System.currentTimeMillis()
        val candidateFiles = listOf(
            File("/system/etc/hosts"),
            File("/etc/hosts"),
        )

        val readableFile = candidateFiles.firstOrNull { file ->
            runCatching { file.exists() && file.canRead() }.getOrDefault(false)
        } ?: return HostsVerificationResult(
            hostsReadable = false,
            adDomainsBlocked = false,
            blockedDomains = emptyList(),
            evaluatedAtMillis = now,
            details = context.getString(R.string
                .storage_message_the_hosts_file_is_unreadable_in_user_space_no_local_blo_101),
        )

        val blocked = mutableSetOf<String>()

        runCatching {
            readableFile.useLines { lines ->
                for (rawLine in lines) {
                    val cleanLine = rawLine.substringBefore('#').trim().lowercase()
                    if (cleanLine.isBlank()) continue

                    val tokens = cleanLine.split(WHITESPACE_REGEX)
                    if (tokens.size < 2) continue

                    val ip = tokens[0]
                    if (ip in SINKHOLE_IPS) {
                        for (index in 1 until tokens.size) {
                            val host = tokens[index]
                            if (MONITORED_AD_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }) {
                                blocked += host
                            }
                        }
                    }
                }
            }
        }

        val sortedBlocked = blocked.sorted()
        val hasBlock = sortedBlocked.isNotEmpty()

        val details = if (hasBlock) {
            context.getString(R.string.storage_message_the_hosts_file_blocks_ad_domains_1_s_103, sortedBlocked
                .take(3).joinToString()) +
                    context.getString(R.string.storage_message_restore_the_original_hosts_file_to_claim_vip_rewards_104)
        } else {
            context.getString(R.string.storage_message_hosts_file_verified_no_ad_domains_are_blocked_105)
        }

        return HostsVerificationResult(
            hostsReadable = true,
            adDomainsBlocked = hasBlock,
            blockedDomains = sortedBlocked,
            evaluatedAtMillis = now,
            details = details,
        )
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")

        private val SINKHOLE_IPS = setOf(
            "0.0.0.0",
            "127.0.0.1",
            "::1",
            "::",
        )

        val MONITORED_AD_DOMAINS: Set<String> = setOf(
            "googleads.g.doubleclick.net",
            "pagead2.googlesyndication.com",
            "admob.com",
            "media.admob.com",
            "pubads.g.doubleclick.net",
            "securepubads.g.doubleclick.net",
            "tpc.googlesyndication.com",
        )
    }
}
