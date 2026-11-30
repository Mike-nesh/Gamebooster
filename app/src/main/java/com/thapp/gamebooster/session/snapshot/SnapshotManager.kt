package com.thapp.gamebooster.session.snapshot

import com.thapp.gamebooster.R

import com.thapp.gamebooster.engines.display.ResolutionManager
import com.thapp.gamebooster.core.shell.ShellRunner
import com.thapp.gamebooster.engines.dnd.DndEngine
import com.thapp.gamebooster.engines.dns.DnsEngine
import com.thapp.gamebooster.session.EmergencyBootRollback
import java.util.UUID
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SnapshotManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val snapshotStore: SnapshotStore,
    private val restoreVerifier: RestoreVerifier,
    private val emergencyBootRollback: EmergencyBootRollback,
    private val dndEngine: DndEngine,
    private val dnsEngine: DnsEngine,
    private val resolutionManager: ResolutionManager,
) {

    suspend fun captureAndPersist(
        targetPackageName: String?,
        shellRunner: ShellRunner?,
        rollbackCommands: List<String> = emptyList(),
    ): SystemSnapshot {
        val dndState = dndEngine.readState()
        val dnsState = dnsEngine.readState()
        val wmState = if (shellRunner != null) {
            resolutionManager.readState(shellRunner)
        } else {
            null
        }

        val snapshot = SystemSnapshot(
            snapshotId = UUID.randomUUID().toString(),
            createdAtMillis = System.currentTimeMillis(),
            targetPackageName = targetPackageName,
            dndInterruptionFilter = dndState.interruptionFilter.takeIf { dndState.isKnown },
            privateDnsMode = dnsState.mode,
            privateDnsSpecifier = dnsState.specifier,
            physicalResolution = wmState?.physical?.toString(),
            overrideResolution = wmState?.override?.toString(),
            restrictedBackgroundUids = emptySet(),
            rollbackCommands = rollbackCommands,
        )

        snapshotStore.save(snapshot)

        rollbackCommands.forEach { primaryCommand ->
            emergencyBootRollback.recordPendingChange(
                actionLabel = context.getString(R.string.storage_message_snapshot_1_s_87, snapshot.snapshotId),
                restoreCommand = primaryCommand,
                snapshotId = snapshot.snapshotId,
            )
        }

        return snapshot
    }

    suspend fun appendRollbackCommand(
        actionLabel: String,
        restoreCommand: String,
    ) {
        val existing = snapshotStore.load()
        if (existing != null) {
            val updated = existing.copy(
                rollbackCommands = (existing.rollbackCommands + restoreCommand).distinct(),
            )
            snapshotStore.save(updated)
        }
        emergencyBootRollback.recordPendingChange(
            actionLabel = actionLabel,
            restoreCommand = restoreCommand,
            snapshotId = existing?.snapshotId,
        )
    }

    suspend fun restoreActiveSnapshot(
        shellRunner: ShellRunner?,
        allowLegacyDns: Boolean = false,
        allowLegacyDnd: Boolean = false,
    ): SnapshotRestoreOutcome {
        val snapshot = snapshotStore.load()
            ?: return SnapshotRestoreOutcome(
                snapshotFound = false,
                commandsExecuted = 0,
                verificationReport = null,
                summary = context.getString(R.string.storage_message_there_was_no_snapshot_pending_restoration_88),
            )

        var executedCount = 0
        var commandsVerified = true
        val commandDetails = mutableListOf<String>()

        snapshot.dndInterruptionFilter?.let { filter ->
            val current = dndEngine.readState()
            if (current.hasPolicyAccess && current.isKnown && current.interruptionFilter == filter) {
                commandDetails += context.getString(R.string
                    .storage_message_do_not_disturb_already_matches_the_recorded_value_89)
            } else if (allowLegacyDnd && dndEngine.hasPolicyAccess()) {
                dndEngine.restore(filter)
                executedCount++
            } else {
                commandsVerified = false
                commandDetails += context.getString(R.string
                    .storage_message_legacy_do_not_disturb_recovery_requires_confirmation_in_90)
            }
        }

        if (snapshot.rollbackCommands.isNotEmpty() && shellRunner == null) {
            commandsVerified = false
            commandDetails += context.getString(R.string
                .storage_message_commands_pending_an_authorized_channel_is_required_91)
        } else if (shellRunner != null) {
            for (command in snapshot.rollbackCommands.asReversed()) {
                if (!allowLegacyDns && command.contains("private_dns_")) {
                    commandsVerified = false
                    commandDetails += context.getString(R.string
                        .storage_message_legacy_dns_recovery_awaits_confirmation_in_settings_93)
                    continue
                }
                val plan = RestoreCommandSpec.parse(command)
                if (plan == null) {
                    commandsVerified = false
                    commandDetails += context.getString(R.string
                        .storage_message_recovery_retained_the_format_is_outside_the_supported_c_94)
                    break
                }
                val output = shellRunner.restore(plan.writeCommand, COMMAND_TIMEOUT_MILLIS)
                if (!output.isSuccess) {
                    commandsVerified = false
                    commandDetails += context.getString(R.string
                        .storage_message_recovery_failed_the_snapshot_was_retained_95)
                    break
                }
                executedCount++
                val observed = shellRunner.run(plan.readCommand, COMMAND_TIMEOUT_MILLIS)
                if (!observed.isSuccess || !plan.verifies(observed.stdout)) {
                    commandsVerified = false
                    commandDetails += context.getString(R.string
                        .storage_message_readback_mismatch_the_effective_state_is_unconfirmed_96)
                    break
                }
            }
        }

        if (snapshot.privateDnsMode != com.thapp.gamebooster.engines.dns.PrivateDnsMode.UNKNOWN) {
            val currentDns = dnsEngine.readState()
            val alreadyOriginal = currentDns.readable && currentDns.mode == snapshot.privateDnsMode &&
                (snapshot.privateDnsMode != com.thapp.gamebooster.engines.dns.PrivateDnsMode.HOSTNAME ||
                    currentDns.specifier == snapshot.privateDnsSpecifier)
            val restored = alreadyOriginal || (allowLegacyDns && dnsEngine.restoreState(shellRunner, snapshot
                .privateDnsMode, snapshot.privateDnsSpecifier))
            if (restored) executedCount++ else {
                commandsVerified = false
                commandDetails += context.getString(R.string
                    .storage_message_legacy_dns_pending_confirm_recovery_in_settings_or_rest_97)
            }
        }
        val basicVerification = restoreVerifier.verify(snapshot, shellRunner)
        val verification = basicVerification.copy(
            allRestored = basicVerification.allRestored && commandsVerified,
            details = basicVerification.details + commandDetails,
        )
        if (verification.allRestored) {
            snapshotStore.clear()
            emergencyBootRollback.acknowledgeSnapshot(snapshot.snapshotId, snapshot.rollbackCommands)
        }

        return SnapshotRestoreOutcome(
            snapshotFound = true,
            commandsExecuted = executedCount,
            verificationReport = verification,
            summary = verification.details.joinToString(separator = " "),
        )
    }

    suspend fun getActiveSnapshot(): SystemSnapshot? = snapshotStore.load()

    private companion object {
        const val COMMAND_TIMEOUT_MILLIS = 3000L
    }
}
