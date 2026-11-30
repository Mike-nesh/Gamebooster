package com.thapp.gamebooster.domain.models

data class AdbEndpoint(
    val host: String,
    val port: Int,
    val serviceName: String,
) {
    init {
        require(host.isNotBlank())
        require(port in 1..65535)
        require(serviceName.isNotBlank())
    }
}
