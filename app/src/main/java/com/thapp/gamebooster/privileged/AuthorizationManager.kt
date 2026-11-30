package com.thapp.gamebooster.privileged

import android.content.Context
import android.os.Build
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.compat.model.AuthorizationState
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbConnectionTransport
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.core.content.edit

@Singleton
class AuthorizationManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val channels: ExecutionChannelManager,
) {
    private val refreshMutex = Mutex()
    private val mutableState = MutableStateFlow(initialUnknownState())
    val state: StateFlow<AuthorizationState> = mutableState.asStateFlow()
    private val prefs = context.getSharedPreferences("authorization_channel", Context.MODE_PRIVATE)

    fun preferredChannel(): AuthorizationChannelPolicy.PreferredChannel {
        val stored = prefs.getString(KEY_PREFERRED, null)
            ?: return AuthorizationChannelPolicy.PreferredChannel.AUTO
        val migrated = AuthorizationChannelPolicy.fromStoredValue(
            stored,
            legacyShellSupported = Build.VERSION.SDK_INT < Build.VERSION_CODES.R,
        )
        if (stored != migrated.name) prefs.edit { putString(KEY_PREFERRED, migrated.name) }
        return migrated
    }

    fun selectPreferredChannel(channel: AuthorizationChannelPolicy.PreferredChannel) {
        // Storing ROOT as a preference does not grant it. Successful explicit
        // verification below enables future AUTO rechecks, never this setter.
        prefs.edit { putString(KEY_PREFERRED, channel.name) }
        // Immediately downgrade until a fresh refresh verifies the new mode.
        mutableState.value = initialUnknownState()
    }

    fun recordExplicitRootVerification(verified: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_ROOT_CONSENT, verified) }
    }

    suspend fun refresh(probeRoot: Boolean = true): AuthorizationState = refreshMutex.withLock {
        val preferred = preferredChannel()
        val wasAutoRootAuthorized = prefs.getBoolean(KEY_AUTO_ROOT_CONSENT, false)
        val resolution = channels.resolve(
            preferred = preferred,
            probeRoot = probeRoot,
            autoRootPreviouslyAuthorized = wasAutoRootAuthorized,
        )
        if (preferred == AuthorizationChannelPolicy.PreferredChannel.ROOT &&
            probeRoot
        ) {
            // An explicit successful ROOT check opts in to AUTO rechecks.
            // A rejected/revoked check revokes that opt-in instead.
            prefs.edit { putBoolean(KEY_AUTO_ROOT_CONSENT, resolution.rootReady) }
        } else if (preferred == AuthorizationChannelPolicy.PreferredChannel.AUTO &&
            wasAutoRootAuthorized && probeRoot && !resolution.rootReady
        ) {
            // Do not repeatedly prompt the superuser manager after revocation
            // or transport failure. ROOT must be authorized explicitly again.
            prefs.edit { putBoolean(KEY_AUTO_ROOT_CONSENT, false) }
        }

        val details = when (resolution.mode) {
            AuthorizationMode.ROOT_DIRECT ->
                "ROOT verificado recientemente con UID 0. Permisos revalidados por operación."
            AuthorizationMode.SHELL_LEGACY ->
                "ADB RSA clásico conectado; UID shell 2000 verificado en puerto " +
                    "${resolution.shellPort}. La activación TCP/IP fue externa."
            AuthorizationMode.SHELL_TLS ->
                "ADB TLS conectado con identidad verificada y UID shell 2000 en puerto " +
                    "${resolution.shellPort}. Se revalidará al ejecutar."
            AuthorizationMode.NORMAL -> when (preferred) {
                AuthorizationChannelPolicy.PreferredChannel.ROOT ->
                    "ROOT no autorizado o no disponible. Modo Normal seguro."
                AuthorizationChannelPolicy.PreferredChannel.SHELL_TLS ->
                    "ADB TLS no conectado o no verificado. Modo Normal seguro."
                AuthorizationChannelPolicy.PreferredChannel.SHELL_LEGACY ->
                    "ADB clásico no conectado o no verificado. Modo Normal seguro."
                AuthorizationChannelPolicy.PreferredChannel.AUTO ->
                    "Sin canal privilegiado verificado. Modo Normal, sin permisos especiales."
                AuthorizationChannelPolicy.PreferredChannel.NORMAL ->
                    "Modo Normal seleccionado."
            }
            else -> "Sin canal privilegiado verificado."
        }

        AuthorizationState(
            mode = resolution.mode,
            isRootAvailable = resolution.rootReady,
            details = details,
            rootUid = resolution.rootEvidence?.uid,
            suBinaryPath = resolution.rootEvidence?.suBinaryPath,
            rootProbePerformed = resolution.rootEvidence != null,
            rootImplementation = resolution.rootEvidence?.implementation?.name,
            rootVersionEvidence = resolution.rootEvidence?.versionEvidence,
            isShellLegacyAvailable =
                resolution.shellReady && resolution.shellTransport == AdbConnectionTransport.LEGACY_RSA,
            isShellTlsAvailable =
                resolution.shellReady && resolution.shellTransport == AdbConnectionTransport.TLS,
            shellUid = if (resolution.shellReady) 2000 else null,
            shellPort = resolution.shellPort,
        ).also { mutableState.value = it }
    }

    fun currentState(): AuthorizationState = mutableState.value

    private fun initialUnknownState() = AuthorizationState(
        mode = AuthorizationMode.NORMAL,
        isRootAvailable = false,
        details = "Modo Normal hasta verificar Shell ADB o ROOT.",
    )

    private companion object {
        const val KEY_PREFERRED = "preferred_channel"
        const val KEY_AUTO_ROOT_CONSENT = "auto_root_consent_verified"
    }
}
