package com.diws.appcloner.data.model

/**
 * Result of compatibility analysis for a given app.
 *
 * Produced by [com.diws.appcloner.core.scanner.CompatibilityAnalyzer].
 * Surfaced on the detail screen before the user clicks Clone.
 *
 * We use a level + reason list pattern so the UI can render
 * appropriate colours and icons without hardcoding strings.
 */
data class CompatibilityReport(
    val level: CompatibilityLevel = CompatibilityLevel.UNKNOWN,

    /**
     * Concise, user-readable reasons for the level.
     * Shown as bullet points on the detail screen.
     */
    val reasons: List<CompatibilityReason> = emptyList()
)

enum class CompatibilityLevel {
    /** We haven't analysed yet. */
    UNKNOWN,

    /**
     * No known blockers. The clone will likely function normally.
     * Example: a simple offline utility app without server-side checks.
     */
    CLONABLE,

    /**
     * Clone can be built and installed, but some features will be broken.
     * Example: Push notifications will fail (Firebase package check),
     * but the core functionality may work.
     */
    LIKELY_LIMITED,

    /**
     * Clone can technically be installed, but will almost certainly crash
     * or be non-functional at runtime.
     * Example: app with Play Integrity check on first launch.
     */
    LIKELY_BROKEN,

    /**
     * We cannot build a valid, installable APK at all.
     * Example: system app on /system partition.
     */
    CANNOT_CLONE
}

data class CompatibilityReason(
    val type: ReasonType,
    val detail: String
)

enum class ReasonType {
    // Blockers
    SYSTEM_APP,
    APK_NOT_READABLE,

    // Warnings
    PLAY_INTEGRITY_LIKELY,     // Installed from Play Store — likely uses Play Integrity
    SPLIT_APK,                 // Multiple APKs require careful re-assembly
    NATIVE_LIBS,               // Native .so files may contain hardcoded package refs
    FIREBASE_LIKELY,           // google-services.json ties to original package
    SAMSUNG_DEVICE_FEATURES,   // May use Samsung Pass, DeX, etc.

    // Positive signals
    SINGLE_APK,
    NO_NATIVE_LIBS,
    SIDELOADED_SOURCE          // Not from Play → less likely to have Integrity checks
}
