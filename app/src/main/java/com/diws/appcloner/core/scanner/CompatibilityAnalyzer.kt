package com.diws.appcloner.core.scanner

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import com.diws.appcloner.data.model.CompatibilityLevel
import com.diws.appcloner.data.model.CompatibilityReason
import com.diws.appcloner.data.model.CompatibilityReport
import com.diws.appcloner.data.model.InstallSource
import com.diws.appcloner.data.model.ReasonType
import com.diws.appcloner.data.model.SplitApkInfo

/**
 * Analyses a [PackageInfo] and produces a [CompatibilityReport].
 *
 * This is a pure function (no IO, no Context) — all inputs are
 * passed explicitly so it is easy to unit-test.
 *
 * # What we check
 *
 * ## Hard blockers
 * 1. **System app** — APK lives on the read-only /system partition.
 *    We can read it but cannot write a modified version back; and even
 *    if we sideload a modified copy, the system app takes precedence.
 *
 * ## Warnings (clone will install but runtime features may break)
 * 2. **Installed from Play Store** — Very likely uses Play Integrity API.
 *    Play Integrity ties the app's integrity verdict to its package name
 *    AND its signing certificate. A re-signed, re-packaged clone will get
 *    an INTEGRITY_VERDICT_NOT_MET response and the app will likely refuse
 *    to function.
 *
 * 3. **Split APKs** — Requires extracting and correctly re-assembling all
 *    splits. Config splits (ABI, density, language) must match the device.
 *    Dynamic feature splits add further complexity.
 *
 * 4. **Native libraries** — The .so files may contain hardcoded package-name
 *    strings compiled in as C string literals. These cannot be patched without
 *    disassembling the binary. Firebase Analytics and Crashlytics native SDKs
 *    are common examples.
 *
 * 5. **Firebase / Google Services likely** — If the app was installed from
 *    the Play Store AND has native libs AND is not an open-source app, it
 *    almost certainly uses Firebase. FCM, Auth, Crashlytics all bind to the
 *    original package + signing cert.
 *
 * ## Positive signals
 * 6. **Single APK** — Simpler extraction path.
 * 7. **No native libs** — All code is in DEX; we can inspect it fully.
 * 8. **Sideloaded** — Not from Play → less likely to call Play Integrity.
 */
object CompatibilityAnalyzer {

    fun analyze(
        pkgInfo: PackageInfo,
        appInfo: ApplicationInfo,
        splits: List<SplitApkInfo>,
        hasNativeLibs: Boolean,
        installSource: InstallSource
    ): CompatibilityReport {
        val reasons = mutableListOf<CompatibilityReason>()
        var worstLevel = CompatibilityLevel.CLONABLE

        // ── Hard blockers ────────────────────────────────────────────
        val isSystem = appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
        if (isSystem) {
            reasons += CompatibilityReason(
                type = ReasonType.SYSTEM_APP,
                detail = "System app — APK is on the read-only /system partition and cannot be re-packaged."
            )
            worstLevel = CompatibilityLevel.CANNOT_CLONE
        }

        // ── Warnings ─────────────────────────────────────────────────
        val fromPlay = installSource == InstallSource.PLAY_STORE
        if (fromPlay) {
            reasons += CompatibilityReason(
                type = ReasonType.PLAY_INTEGRITY_LIKELY,
                detail = "Installed from Google Play — likely uses Play Integrity API, which " +
                        "validates both the package name and the signing certificate. " +
                        "A re-signed clone will almost certainly fail this check."
            )
            worstLevel = worst(worstLevel, CompatibilityLevel.LIKELY_BROKEN)
        }

        if (splits.isNotEmpty()) {
            reasons += CompatibilityReason(
                type = ReasonType.SPLIT_APK,
                detail = "Uses ${splits.size} split APK${if (splits.size > 1) "s" else ""} " +
                        "(${splits.joinToString { it.name }}). " +
                        "All splits must be extracted, modified, and re-signed together."
            )
            worstLevel = worst(worstLevel, CompatibilityLevel.LIKELY_LIMITED)
        }

        if (hasNativeLibs) {
            reasons += CompatibilityReason(
                type = ReasonType.NATIVE_LIBS,
                detail = "Contains native .so libraries. These may include hardcoded package-name " +
                        "strings or certificate hashes that cannot be patched without " +
                        "binary disassembly."
            )
            worstLevel = worst(worstLevel, CompatibilityLevel.LIKELY_LIMITED)
        }

        // Firebase heuristic: Play Store + native libs → almost certain Firebase
        if (fromPlay && hasNativeLibs) {
            reasons += CompatibilityReason(
                type = ReasonType.FIREBASE_LIKELY,
                detail = "High probability of Firebase SDK usage (FCM, Crashlytics, Analytics). " +
                        "These are tied to the original package name and signing cert. " +
                        "Push notifications and crash reporting will not work in the clone."
            )
            // Level already LIKELY_BROKEN from Play Integrity; don't downgrade further here
        }

        // Samsung-specific heuristics
        if (installSource == InstallSource.SAMSUNG_GALAXY_STORE) {
            reasons += CompatibilityReason(
                type = ReasonType.SAMSUNG_DEVICE_FEATURES,
                detail = "Installed from Galaxy Store — may use Samsung-specific APIs " +
                        "(Samsung Pass, Knox, DeX) that require the original package identity."
            )
            worstLevel = worst(worstLevel, CompatibilityLevel.LIKELY_LIMITED)
        }

        // ── Positive signals ─────────────────────────────────────────
        if (splits.isEmpty()) {
            reasons += CompatibilityReason(
                type = ReasonType.SINGLE_APK,
                detail = "Single APK — straightforward extraction path."
            )
        }
        if (!hasNativeLibs) {
            reasons += CompatibilityReason(
                type = ReasonType.NO_NATIVE_LIBS,
                detail = "No native libraries — all code is in Dalvik bytecode which can be inspected and patched."
            )
        }
        if (installSource == InstallSource.SIDELOADED) {
            reasons += CompatibilityReason(
                type = ReasonType.SIDELOADED_SOURCE,
                detail = "Not from Play Store — less likely to use Play Integrity API."
            )
        }

        return CompatibilityReport(
            level = worstLevel,
            reasons = reasons
        )
    }

    /** Returns the more severe of two [CompatibilityLevel]s. */
    private fun worst(a: CompatibilityLevel, b: CompatibilityLevel): CompatibilityLevel =
        if (b.ordinal > a.ordinal) b else a
}
