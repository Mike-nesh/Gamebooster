package com.thapp.gamebooster.session.profile

internal fun testProfileRepository(store: GameProfileStore) = GameProfileRepository(store) { it.toString() }
