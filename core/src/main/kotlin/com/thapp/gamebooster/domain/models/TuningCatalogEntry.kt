package com.thapp.gamebooster.domain.models

import com.thapp.gamebooster.core.operation.CatalogTextKey
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.operation.OperationMode

data class TuningCatalogEntry(
    val id: OperationId,
    val category: CatalogTextKey,
    val title: CatalogTextKey,
    val mechanism: CatalogTextKey,
    val mode: OperationMode,
    val reversible: Boolean,
    val requiresGame: Boolean,
    val available: Boolean,
)
