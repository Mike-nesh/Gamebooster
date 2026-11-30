package com.thapp.gamebooster.core.operation

object OperationQuarantine {
    fun reason(id: OperationId): CatalogTextKey? = OperationRegistry.get(id).blockReason
}
