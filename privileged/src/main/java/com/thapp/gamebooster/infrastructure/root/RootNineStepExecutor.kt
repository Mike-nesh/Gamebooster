package com.thapp.gamebooster.infrastructure.root

import com.thapp.gamebooster.privileged.command.SettingValue
import com.thapp.gamebooster.privileged.command.SystemCommand
import com.thapp.gamebooster.privileged.root.RootEngine
import javax.inject.Inject

interface RootRecoveryJournal {
    suspend fun saveOriginal(command: SystemCommand.ApplyValue, previousValue: String): Boolean
    suspend fun markRestored(command: SystemCommand.ApplyValue): Boolean
    suspend fun markVerified(command: SystemCommand.ApplyValue): Boolean
}

data class RootExecutionReport(
    val verified: Boolean,
    val stepsCompleted: Int,
    val rolledBack: Boolean,
    val reason: String,
)

class RootNineStepExecutor @Inject constructor(
    private val rootEngine: RootEngine,
) {
    suspend fun apply(
        command: SystemCommand.ApplyValue,
        journal: RootRecoveryJournal,
        userConfirmed: Boolean,
    ): RootExecutionReport {
        if (!userConfirmed) return RootExecutionReport(false, 0, false, "User confirmation required")
        if (!RootCatalogWhitelist.canMutate(command))
            return RootExecutionReport(false, 1, false, "Not in ROOT mutation catalog")
        val probe = rootEngine.probe(forceRefresh = true)
        if (!probe.available || probe.uid != 0)
            return RootExecutionReport(false, 2, false, "ROOT identity is not verified")

        val before = rootEngine.execute(SystemCommand.ReadValue(command.value.key), 3000L)
        if (!before.isSuccess || before.stdout.isBlank())
            return RootExecutionReport(false, 3, false, "Cannot capture previous setting")
        val previous = before.stdout.trim()
        val restoreValue = runCatching {
            SettingValue.of(command.value.key, previous)
        }.getOrNull() ?: return RootExecutionReport(false, 3, false, "Previous value is not restorable")
        if (!journal.saveOriginal(command, previous))
            return RootExecutionReport(false, 4, false, "Could not persist recovery journal")

        val wrote = rootEngine.execute(command, 5000L)
        val observed = if (wrote.isSuccess) {
            rootEngine.execute(SystemCommand.ReadValue(command.value.key), 3000L)
        } else null
        if (observed?.isSuccess == true && observed.stdout.trim() == command.value.raw.trim()) {
            val marked = journal.markVerified(command)
            return RootExecutionReport(marked, if (marked) 9 else 8, false,
                if (marked) "Applied and verified" else "Applied, but recovery journal must be reconciled")
        }
        val recovery = rootEngine.execute(SystemCommand.RestoreValue(restoreValue), 5000L)
        val verifiedRecovery = if (recovery.isSuccess) {
            rootEngine.execute(SystemCommand.ReadValue(command.value.key), 3000L)
        } else null
        val rolledBack = verifiedRecovery?.isSuccess == true && verifiedRecovery.stdout.trim() == previous
        val journalCleared = rolledBack && journal.markRestored(command)
        return RootExecutionReport(false, 8, rolledBack && journalCleared,
            if (rolledBack && journalCleared) "Verification failed; original value restored"
            else "Recovery incomplete; journal retained")
    }
}
