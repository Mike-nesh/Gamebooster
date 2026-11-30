package com.thapp.gamebooster.domain.models

data class RootMutation(
    val path: String,
    val expectedValue: String,
    val requestedValue: String,
) {
    init {
        require(path.startsWith("/"))
        require(expectedValue.isNotBlank())
        require(requestedValue.isNotBlank())
    }
}
