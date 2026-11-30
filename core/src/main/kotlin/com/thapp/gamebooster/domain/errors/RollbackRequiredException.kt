package com.thapp.gamebooster.domain.errors

class RollbackRequiredException(val snapshotId: String) :
    BoosterDomainException("Rollback remains pending for snapshot $snapshotId")
