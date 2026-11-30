package com.thapp.gamebooster.core.operation

import com.thapp.gamebooster.core.result.OperationReport

enum class BatchOutcome {
    EMPTY, VERIFIED, INCOMPLETE, FAILED,
}

data class BatchSummary(
    val outcome: BatchOutcome,
    val verified: Int,
    val appliedNotVerified: Int,
    val failed: Int,
    val skipped: Int,
)

object BatchOutcomeEvaluator {
    fun evaluate(reports: List<OperationReport>): BatchSummary {
        var verified = 0
        var unverified = 0
        var failed = 0
        var skipped = 0
        for (report in reports) {
            when {
                report.execution == OperationReport.ExecutionOutcome.FAILED ||
                        report.verification.isFailureOrDenied -> failed++
                report.execution == OperationReport.ExecutionOutcome.NOT_EXECUTED -> skipped++
                report.execution == OperationReport.ExecutionOutcome.APPLIED &&
                        report.verification.isConfirmedSuccess && report.error == null -> verified++
                else -> unverified++
            }
        }
        val outcome = when {
            failed > 0 -> BatchOutcome.FAILED
            reports.isEmpty() || skipped == reports.size -> BatchOutcome.EMPTY
            unverified > 0 || skipped > 0 -> BatchOutcome.INCOMPLETE
            verified == reports.size -> BatchOutcome.VERIFIED
            else -> BatchOutcome.INCOMPLETE
        }
        return BatchSummary(outcome, verified, unverified, failed, skipped)
    }
}
