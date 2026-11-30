package com.thapp.gamebooster.entities.catalog

import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.operation.OperationMode

data class CatalogOperationUiModel(
    val id: OperationId,
    val category: CatalogCategoryUiModel,
    val title: String,
    val mechanism: String,
    val requiredMode: OperationMode,
    val options: List<CatalogOptionUiModel>,
    val blockReason: String?,
    val manualWarning: String?,
    val requiresGame: Boolean,
) {
    val number: Int get() = id.legacyNumber
    val isAvailable: Boolean get() = blockReason == null
}
