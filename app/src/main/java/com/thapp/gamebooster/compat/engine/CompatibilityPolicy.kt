package com.thapp.gamebooster.compat.engine

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.operation.OperationMode
import com.thapp.gamebooster.domain.policies.compat.CompatibilityPolicy as DomainCompatibilityPolicy

object CompatibilityPolicy {
    fun channelReady(
        mode: AuthorizationMode,
        uid: Int?,
        running: Boolean,
        granted: Boolean,
    ): Boolean = DomainCompatibilityPolicy.channelReady(mode, uid, running, granted)

    fun accepts(required: OperationMode, selected: AuthorizationMode): Boolean =
        DomainCompatibilityPolicy.accepts(required, selected)
}
