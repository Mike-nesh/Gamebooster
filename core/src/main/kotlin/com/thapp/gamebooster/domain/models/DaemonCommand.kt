package com.thapp.gamebooster.domain.models

import com.thapp.gamebooster.core.operation.OperationId

data class DaemonCommand(
    val id: OperationId,
    val parameters: Map<String, String>,
    val timeoutMillis: Long = 3000L,
) {
    init {
        require(timeoutMillis in 1L..60000L)
        require(parameters.size <= 64)
        require(parameters.all { (key, value) ->
            key.isNotBlank() && key.length <= 128 && value.length <= 4096
        })
    }
}
