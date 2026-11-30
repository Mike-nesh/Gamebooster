package com.thapp.gamebooster.session.detection

/**
 * App discovery across Android 7 through Android 17.
 *
 * Android 8/API 26 introduced ApplicationInfo.category; Android 7/7.1
 * exposes game classification through FLAG_IS_GAME (available since API 21).
 * The caller must only read ApplicationInfo.category after the API 26 check.
 */
internal object GameCategoryCompat {
    // ApplicationInfo.CATEGORY_GAME and FLAG_IS_GAME, represented as simple
    // integer values so classification can be unit tested on a desktop JVM.
    private const val CATEGORY_GAME = 0
    private const val FLAG_IS_GAME = 0x02000000

    fun isGame(androidApi: Int, category: Int?, flags: Int): Boolean =
        if (androidApi >= 26)
            category == CATEGORY_GAME
        else
            (flags and FLAG_IS_GAME) != 0
}
