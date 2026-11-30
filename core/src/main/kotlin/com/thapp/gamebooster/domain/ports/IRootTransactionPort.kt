package com.thapp.gamebooster.domain.ports

import com.thapp.gamebooster.domain.models.RootMutation
import com.thapp.gamebooster.domain.models.RootMutationResult

interface IRootTransactionPort {
    suspend fun apply(mutations: List<RootMutation>): RootMutationResult
    suspend fun rollback(): RootMutationResult
}
