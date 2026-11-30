// RUTA EXACTA: app/src/main/java/com/thapp/gamebooster/session/BootCompletedReceiver.kt
package com.thapp.gamebooster.session

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@AndroidEntryPoint
class BootCompletedReceiver : BroadcastReceiver() {
    @Inject lateinit var coordinator: SessionCoordinator

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        // Cuando el almacenamiento credencial está desbloqueado, ejecutamos la recuperación completa de los diarios.
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                coordinator.recoverOnStartup(timeoutMillis = 6000L)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("GameBoosterRollback", "Recuperación pendiente; se conservan los registros", error)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
