package com.diws.appcloner.data.model

import android.graphics.drawable.Drawable

/**
 * Full detail about a single installed application.
 *
 * Loaded on demand (IO thread) when the user opens the detail screen.
 * Richer than [InstalledApp] — includes per-split sizes, ABI list,
 * and a [CompatibilityReport] from [CompatibilityAnalyzer].
 */
data class AppDetail(
    // ── Identity ────────────────────────────────────────────────────
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,

    // ── APK file information ─────────────────────────────────────────
    /** Absolute path to the base APK (always present). */
    val baseApkPath: String,

    /** File size of the base APK in bytes. */
    val baseApkBytes: Long,

    /**
     * Split APK entries — one per split.
     * Empty for single-APK installs.
     */
    val splits: List<SplitApkInfo> = emptyList(),

    /** Sum of [baseApkBytes] + all split sizes. */
    val totalApkBytes: Long = baseApkBytes + splits.sumOf { it.sizeBytes },

    // ── App metadata ─────────────────────────────────────────────────
    val installSource: InstallSource = InstallSource.UNKNOWN,
    val isSystemApp: Boolean = false,
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L,

    // ── Native library info ──────────────────────────────────────────
    /** True if the app ships .so files. */
    val hasNativeLibs: Boolean = false,

    /** ABI list from ApplicationInfo.nativeLibraryDir split detection,
     *  e.g. ["arm64-v8a", "x86_64"] */
    val abiList: List<String> = emptyList(),

    // ── Compatibility ────────────────────────────────────────────────
    val compatibility: CompatibilityReport = CompatibilityReport(),

    // ── Icon (loaded by Coil — not Room) ────────────────────────────
    val icon: Drawable? = null
)

data class SplitApkInfo(
    /** Internal split name e.g. "config.arm64_v8a", "config.hdpi", "feature_chat" */
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val splitType: SplitType
)

enum class SplitType {
    CONFIG_ABI,       // e.g. config.arm64_v8a
    CONFIG_DENSITY,   // e.g. config.hdpi
    CONFIG_LANGUAGE,  // e.g. config.en
    FEATURE,          // Dynamic feature module
    UNKNOWN
}
