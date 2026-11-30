package com.thapp.gamebooster.core.operation

/** Implemented adapters, not evidence that a particular device supports an operation. */
object CatalogExecutionPolicy {
    val rootAdapters: Set<Int> = setOf(86, 89, 92, 96, 98, 102, 111, 128, 129)
    val replacementAdapters: Set<Int> = setOf(17, 43, 30, 27, 57, 64) + rootAdapters
    val adapterValidatedInputs: Set<Int> = replacementAdapters + setOf(20, 26, 60, 61)

    /** Cancelling a posted notification cannot be undone by a settings rollback. */
    fun requiresManualConfirmation(descriptor: OperationDescriptor): Boolean =
        descriptor.manualWarning != null || descriptor.id.requiredMode == OperationMode.ROOT ||
            descriptor.id == OperationId.BLOQUEAR_NOTIFICACIONES_DE_APPS_NO_JUEGO

    fun blockReason(descriptor: OperationDescriptor): CatalogTextKey? =
        if (descriptor.id.legacyNumber in replacementAdapters) null else descriptor.blockReason
}
