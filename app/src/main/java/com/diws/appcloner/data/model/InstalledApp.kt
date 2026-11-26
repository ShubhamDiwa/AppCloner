package com.diws.appcloner.data.model

import android.graphics.drawable.Drawable

/**
 * Lightweight representation of an installed application.
 *
 * Used for the home screen list — fast to build, safe to pass through
 * StateFlow and ViewModels without retaining Context references.
 *
 * Full detail (APK paths, sizes, compatibility) lives in [AppDetail],
 * loaded on demand when the user opens the detail screen.
 */
data class InstalledApp(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,

    /** Total on-disk size of all APK files (base + splits) in bytes. */
    val totalApkBytes: Long = 0L,

    /** Number of split APK files (0 means single-APK app). */
    val splitCount: Int = 0,

    /** True when splitCount > 0. */
    val hasMultipleApks: Boolean = splitCount > 0,

    /** Whether this app was installed from the Play Store. */
    val installSource: InstallSource = InstallSource.UNKNOWN,

    /** True when FLAG_SYSTEM is set — app lives on the read-only /system partition. */
    val isSystemApp: Boolean = false,

    /** Whether the app ships native .so libraries. */
    val hasNativeLibs: Boolean = false,

    /** epoch millis — 0 if unavailable */
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L,

    /** Lazily loaded — not persisted in Room. Coil loads this on demand. */
    val icon: Drawable? = null
)

enum class InstallSource {
    PLAY_STORE,
    SAMSUNG_GALAXY_STORE,
    AMAZON_APPSTORE,
    SIDELOADED,       // Installed via adb or manual APK install
    SYSTEM,           // Pre-installed with the ROM
    UNKNOWN
}
