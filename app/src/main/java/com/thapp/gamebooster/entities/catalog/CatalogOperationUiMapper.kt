package com.thapp.gamebooster.entities.catalog

import com.thapp.gamebooster.core.operation.CatalogExecutionPolicy
import com.thapp.gamebooster.core.operation.CatalogTextKey
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.core.operation.OperationRegistry

class CatalogOperationUiMapper(
    private val resolveText: (CatalogTextKey) -> String,
) {
    fun all(): List<CatalogOperationUiModel> = OperationId.entries.map { id ->
        val descriptor = OperationRegistry.get(id)
        CatalogOperationUiModel(
            id = id,
            category = CatalogCategoryUiModel(descriptor.category, resolveText(descriptor.category)),
            title = resolveText(descriptor.displayTitle),
            mechanism = resolveText(descriptor.displayMechanism),
            requiredMode = descriptor.requiredMode,
            options = descriptor.options.map { option ->
                CatalogOptionUiModel(option.value, resolveText(option.label))
            },
            blockReason = CatalogExecutionPolicy.blockReason(descriptor)?.let(resolveText),
            manualWarning = descriptor.manualWarning?.let(resolveText),
            requiresGame = descriptor.requiresGame,
        )
    }
}
