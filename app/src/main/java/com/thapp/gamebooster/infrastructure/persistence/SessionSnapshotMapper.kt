package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.engines.dns.PrivateDnsMode
import com.thapp.gamebooster.session.snapshot.SystemSnapshot

object SessionSnapshotMapper {
    fun toEntity(snapshot: SystemSnapshot): SessionSnapshotEntity =
        SessionSnapshotEntity(
            snapshotId = snapshot.snapshotId,
            createdAtMillis = snapshot.createdAtMillis,
            targetPackageName = snapshot.targetPackageName,
            dndInterruptionFilter = snapshot.dndInterruptionFilter,
            privateDnsMode = snapshot.privateDnsMode.rawValue,
            privateDnsSpecifier = snapshot.privateDnsSpecifier,
            physicalResolution = snapshot.physicalResolution,
            overrideResolution = snapshot.overrideResolution,
            restrictedBackgroundUidsPayload = SnapshotUidCodec.encode(snapshot.restrictedBackgroundUids),
            rollbackCommandsPayload = SnapshotCommandCodec.encode(snapshot.rollbackCommands),
        )

    fun toLegacy(entity: SessionSnapshotEntity): SystemSnapshot = SystemSnapshot(
        snapshotId = entity.snapshotId,
        createdAtMillis = entity.createdAtMillis,
        targetPackageName = entity.targetPackageName,
        dndInterruptionFilter = entity.dndInterruptionFilter,
        privateDnsMode = PrivateDnsMode.fromRaw(entity.privateDnsMode),
        privateDnsSpecifier = entity.privateDnsSpecifier,
        physicalResolution = entity.physicalResolution,
        overrideResolution = entity.overrideResolution,
        restrictedBackgroundUids = SnapshotUidCodec.decode(entity.restrictedBackgroundUidsPayload),
        rollbackCommands = SnapshotCommandCodec.decode(entity.rollbackCommandsPayload),
    )
}
