package com.thapp.gamebooster.session.snapshot

import com.thapp.gamebooster.R

import com.thapp.gamebooster.engines.display.ResolutionManager
import com.thapp.gamebooster.core.shell.ShellRunner
import com.thapp.gamebooster.engines.dnd.DndEngine
import com.thapp.gamebooster.engines.dns.DnsEngine
import com.thapp.gamebooster.engines.dns.PrivateDnsMode
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RestoreVerifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dndEngine: DndEngine,
    private val dnsEngine: DnsEngine,
    private val resolutionManager: ResolutionManager,
) {

    suspend fun verify(
        expected: SystemSnapshot,
        shellRunner: ShellRunner?,
    ): RestoreVerificationReport {
        val details = mutableListOf<String>()

        val dndOk = if (expected.dndInterruptionFilter == null) {
            true
        } else {
            val currentDnd = dndEngine.readState()
            val matches = currentDnd.hasPolicyAccess && currentDnd.isKnown &&
                    currentDnd.interruptionFilter == expected.dndInterruptionFilter
            if (matches) {
                details += context.getString(R.string.storage_message_do_not_disturb_restored_80)
            } else {
                details += context.getString(
                    R.string.storage_message_do_not_disturb_expected_1_s_found_2_s_81,
                        (expected.dndInterruptionFilter).toString(), (currentDnd.interruptionFilter).toString())
            }
            matches
        }

        val dnsOk = if (expected.privateDnsMode == PrivateDnsMode.UNKNOWN) {
            true
        } else {
            val currentDns = dnsEngine.readState()
            val modeMatches = currentDns.readable && currentDns.mode == expected.privateDnsMode
            val hostMatches = when (expected.privateDnsMode) {
                PrivateDnsMode.HOSTNAME -> currentDns.specifier == expected.privateDnsSpecifier
                else -> true
            }
            val matches = modeMatches && hostMatches
            if (matches) {
                details += context.getString(R.string.storage_message_private_dns_restored_1_s_82,
                    currentDns.mode.rawValue)
            } else {
                details += context.getString(R.string.storage_message_private_dns_expected_1_s_found_2_s_83,
                    expected.privateDnsMode.rawValue, currentDns.mode.rawValue)
            }
            matches
        }

        val resolutionOk = if (expected.physicalResolution == null && expected.overrideResolution == null) {
            true
        } else if (shellRunner == null) {
            details += context.getString(
                R.string.storage_message_resolution_unverified_an_authorized_read_channel_is_req_84)
            false
        } else {
            val wmState = resolutionManager.readState(shellRunner)
            val currentOverride = wmState?.override?.toString()
            val matches = wmState != null && currentOverride == expected.overrideResolution
            if (matches) {
                details += context.getString(R.string.storage_message_resolution_restored_1_s_85,
                    wmState.effective ?: expected.physicalResolution)
            } else {
                details += context.getString(
                    R.string.storage_message_resolution_override_expected_1_s_found_2_s_86,
                        expected.overrideResolution ?: "ninguno", currentOverride ?: "ninguno")
            }
            matches
        }

        return RestoreVerificationReport(
            allRestored = dndOk && dnsOk && resolutionOk,
            dndRestored = dndOk,
            dnsRestored = dnsOk,
            resolutionRestored = resolutionOk,
            details = details,
        )
    }
}
