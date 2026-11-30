package com.thapp.gamebooster.ui.games

/** Groups the three card callbacks so the composable keeps a small parameter list. */
internal data class GameCardActions(
    val onPlay: () -> Unit,
    val onConfigure: () -> Unit,
    val onRemove: () -> Unit,
)
