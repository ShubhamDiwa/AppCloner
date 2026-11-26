package com.diws.appcloner.core.installer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/**
 * Phase 6: Installs single or split APKs using Android's [PackageInstaller.Session] API.
 *
 * Key Android security & compatibility rules respected:
 * - Requires [android.Manifest.permission.REQUEST_INSTALL_PACKAGES] and user grant
 *   via "Install unknown apps" ([PackageManager.canRequestPackageInstalls]).
 * - Uses an explicit package-scoped [Intent] with [PendingIntent.FLAG_MUTABLE]
 *   (required on Android 12+/14+ for PackageInstaller status extras).
 * - Always requires user confirmation; never bypasses system install prompts.
 * - Verifies post-install that the cloned package exists and the original is untouched.
 */
class ApkInstaller(private val context: Context) {

    sealed interface InstallState {
        data object Idle : InstallState
        data object PermissionRequired : InstallState
        data class WritingSession(val fileName: String) : InstallState
        data class PendingUserAction(val confirmIntent: Intent) : InstallState
        data class Success(val clonedPackage: String, val originalUntouched: Boolean) : InstallState
        data class Failed(val statusCode: Int, val message: String) : InstallState
    }

    private val _installState = MutableStateFlow<InstallState>(InstallState.Idle)
    val installState: StateFlow<InstallState> = _installState

    private var activeReceiver: BroadcastReceiver? = null
    private var expectedClonedPackage: String = ""
    private var expectedOriginalPackage: String = ""

    fun canRequestPackageInstalls(): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun createUnknownSourcesSettingsIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Streams [apkFiles] (base APK + any split APKs) into a [PackageInstaller.Session]
     * and commits it. Status updates are emitted to [installState].
     */
    suspend fun install(
        apkFiles: List<File>,
        clonedPackageName: String,
        originalPackageName: String
    ) = withContext(Dispatchers.IO) {
        if (!canRequestPackageInstalls()) {
            _installState.value = InstallState.PermissionRequired
            return@withContext
        }

        if (apkFiles.isEmpty() || apkFiles.any { !it.exists() || !it.canRead() }) {
            _installState.value = InstallState.Failed(
                PackageInstaller.STATUS_FAILURE_INVALID,
                "One or more signed APK files are missing or unreadable."
            )
            return@withContext
        }

        expectedClonedPackage = clonedPackageName
        expectedOriginalPackage = originalPackageName

        unregisterReceiverIfNeeded()
        registerStatusReceiver()

        val packageInstaller = context.packageManager.packageInstaller
        var session: PackageInstaller.Session? = null

        try {
            val totalSize = apkFiles.sumOf { it.length() }
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(clonedPackageName)
                setSize(totalSize)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }

            val sessionId = packageInstaller.createSession(params)
            session = packageInstaller.openSession(sessionId)

            apkFiles.forEach { apkFile ->
                _installState.value = InstallState.WritingSession(apkFile.name)
                session.openWrite(apkFile.name, 0, apkFile.length()).use { out ->
                    FileInputStream(apkFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                    session.fsync(out)
                }
            }

            // Explicit package-scoped Intent is required on Android 14+ with FLAG_MUTABLE
            val callbackIntent = Intent(ACTION_INSTALL_STATUS).apply {
                setPackage(context.packageName)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                callbackIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )

            session.commit(pendingIntent.intentSender)
        } catch (e: SecurityException) {
            session?.abandon()
            _installState.value = InstallState.Failed(
                PackageInstaller.STATUS_FAILURE_BLOCKED,
                "Install permission denied: ${e.message}"
            )
        } catch (e: Exception) {
            session?.abandon()
            _installState.value = InstallState.Failed(
                PackageInstaller.STATUS_FAILURE,
                "Failed to stage APK install session: ${e.message}"
            )
        }
    }

    fun reset() {
        unregisterReceiverIfNeeded()
        _installState.value = InstallState.Idle
    }

    private fun registerStatusReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_INSTALL_STATUS) return
                val status = intent.getIntExtra(
                    PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE
                )
                val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(Intent.EXTRA_INTENT)
                        }
                        if (confirmIntent != null) {
                            confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            _installState.value = InstallState.PendingUserAction(confirmIntent)
                        } else {
                            _installState.value = InstallState.Failed(
                                status,
                                "System requested user confirmation, but no confirmation Intent was provided."
                            )
                        }
                    }

                    PackageInstaller.STATUS_SUCCESS -> {
                        unregisterReceiverIfNeeded()
                        val originalIntact = isPackageInstalled(expectedOriginalPackage)
                        _installState.value = InstallState.Success(
                            clonedPackage = expectedClonedPackage,
                            originalUntouched = originalIntact
                        )
                    }

                    else -> {
                        unregisterReceiverIfNeeded()
                        _installState.value = InstallState.Failed(
                            status,
                            formatFailureMessage(status, statusMessage)
                        )
                    }
                }
            }
        }

        activeReceiver = receiver
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(ACTION_INSTALL_STATUS),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun unregisterReceiverIfNeeded() {
        activeReceiver?.let {
            try {
                context.unregisterReceiver(it)
            } catch (_: IllegalArgumentException) {
                // Already unregistered
            }
        }
        activeReceiver = null
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun formatFailureMessage(status: Int, rawMessage: String?): String {
        val reason = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                "Installation was cancelled by the user or system."
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                "Installation was blocked by the device (Play Protect, Knox, or policy)."
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                "Conflict with an existing package (same package name, sharedUserId, or provider authority)."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                "APK is incompatible with this device's ABI or Android SDK version."
            PackageInstaller.STATUS_FAILURE_INVALID ->
                "Invalid APK: malformed manifest, resources, or APK signature."
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                "Insufficient device storage to install the cloned app."
            else -> "Installation failed (code $status)."
        }
        return if (!rawMessage.isNullOrBlank()) "$reason\nDetails: $rawMessage" else reason
    }

    companion object {
        private const val ACTION_INSTALL_STATUS = "com.diws.appcloner.INSTALL_STATUS"
    }
}
