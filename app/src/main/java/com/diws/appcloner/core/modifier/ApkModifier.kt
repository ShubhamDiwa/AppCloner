package com.diws.appcloner.core.modifier

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.diws.appcloner.core.apk.ApkExtractor
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.ResXmlAttribute
import com.reandroid.arsc.chunk.xml.ResXmlElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Phase 4: Modifies APK package identity (base + split APKs) and performs
 * static analysis for hardcoded package names, signature checks, and native
 * library compatibility.
 *
 * Uses ARSCLib (pure Java, no root or desktop aapt2 required) to edit
 * binary AndroidManifest.xml (AXML) and resources.arsc directly on-device.
 */
class ApkModifier(private val context: Context) {

    data class ModificationReport(
        val originalPackage: String,
        val clonedPackage: String,
        val rewrittenAuthorities: Int,
        val rewrittenPermissions: Int,
        val hardcodedDexPackageRefs: Int,
        val signatureIndicators: List<String>,
        val nativeAbisFound: List<String>,
        val nativeLibContainsPackage: Boolean,
        val abiCompatible: Boolean,
        val warnings: List<String>
    )

    sealed interface ModificationResult {
        data class Success(
            val modifiedBaseApk: File,
            val modifiedSplitApks: List<File>,
            val minSdkVersion: Int,
            val report: ModificationReport
        ) : ModificationResult

        data class Failed(
            val reason: String,
            val cause: Throwable? = null
        ) : ModificationResult
    }

    /**
     * Generates a unique, valid Android package name for the clone that
     * does not collide with any currently installed package.
     */
    fun generateUniquePackageName(originalPackage: String): String {
        val sanitized = originalPackage
            .lowercase()
            .replace(Regex("[^a-z0-9.]"), "_")
            .split(".")
            .filter { it.isNotBlank() }
            .joinToString("_") { part ->
                if (part.first().isDigit()) "p$part" else part
            }
            .take(40)
            .trimEnd('_')

        val baseCandidate = "com.diws.clone.$sanitized"
        if (!isPackageInstalled(baseCandidate)) return baseCandidate

        var index = 2
        while (index < 100) {
            val candidate = "${baseCandidate}_$index"
            if (!isPackageInstalled(candidate)) return candidate
            index++
        }
        return "${baseCandidate}_${System.currentTimeMillis() % 10000}"
    }

    /**
     * Modifies the extracted base APK and any split APKs, placing the
     * unsigned modified APKs in `<workDir>/modified/`.
     */
    suspend fun modify(
        extraction: ApkExtractor.ExtractionResult.Success,
        originalPackage: String,
        clonedPackage: String,
        appLabel: String,
        onStatus: (String) -> Unit = {}
    ): ModificationResult = withContext(Dispatchers.IO) {
        try {
            val modifiedDir = File(extraction.workDir, "modified")
            if (modifiedDir.exists()) modifiedDir.deleteRecursively()
            modifiedDir.mkdirs()

            onStatus("Loading base APK manifest and resources…")
            val baseModule = ApkModule.loadApkFile(extraction.baseApk)

            if (!baseModule.hasAndroidManifest()) {
                baseModule.close()
                return@withContext ModificationResult.Failed(
                    "Base APK does not contain a valid AndroidManifest.xml."
                )
            }

            // 1. Static inspection before/alongside modification
            onStatus("Scanning DEX & native libraries for identity checks…")
            val dexStats = scanDexFiles(baseModule, originalPackage)
            val nativeStats = scanNativeLibs(baseModule, originalPackage)

            // 2. Modify base APK manifest + resources.arsc
            onStatus("Rewriting package identity to $clonedPackage…")
            val manifest = baseModule.androidManifest
            val minSdk = extractMinSdk(manifest.manifestElement)

            // Remove sharedUserId if present (otherwise Android rejects mismatched signature)
            manifest.manifestElement?.removeAttributesWithName("sharedUserId")

            // Update package name in manifest & resources.arsc
            baseModule.packageName = clonedPackage
            manifest.packageName = clonedPackage

            // Update app label so user can tell original vs clone apart
            manifest.setApplicationLabel("$appLabel (Clone)")

            // Rewrite <provider android:authorities="..."> to prevent INSTALL_FAILED_CONFLICTING_PROVIDER
            val rewrittenAuthorities = rewriteProviderAuthorities(
                manifest.listApplicationElementsByTag("provider"),
                originalPackage,
                clonedPackage
            )

            // Rewrite custom <permission> & <uses-permission> to prevent INSTALL_FAILED_DUPLICATE_PERMISSION
            val rewrittenPermissions = rewriteCustomPermissions(
                manifest.manifestElement,
                originalPackage,
                clonedPackage
            )

            // Strip existing signatures so Phase 5 can sign cleanly
            stripExistingSignatures(baseModule)

            // Add parallel-lines ("||") clone badge onto launcher icons
            onStatus("Adding clone badge to app icon…")
            IconBadger.badgeLauncherIcons(baseModule)

            baseModule.refreshManifest()
            if (baseModule.hasTableBlock()) {
                baseModule.refreshTable()
            }

            onStatus("Writing modified base.apk…")
            val outBase = File(modifiedDir, "base.apk")
            baseModule.writeApk(outBase)
            baseModule.close()

            if (!outBase.exists() || outBase.length() == 0L) {
                return@withContext ModificationResult.Failed("Failed to write modified base.apk.")
            }

            // 3. Modify all split APKs so their manifest package matches clonedPackage
            val outSplits = mutableListOf<File>()
            extraction.splitApks.forEachIndexed { idx, split ->
                onStatus("Updating split ${idx + 1}/${extraction.splitApks.size}: ${split.name}…")
                val splitModule = ApkModule.loadApkFile(split.file)
                if (splitModule.hasAndroidManifest()) {
                    splitModule.androidManifest.packageName = clonedPackage
                    splitModule.packageName = clonedPackage
                    splitModule.refreshManifest()
                }
                stripExistingSignatures(splitModule)
                IconBadger.badgeSplitIcons(splitModule)
                val outSplit = File(modifiedDir, split.file.name)
                splitModule.writeApk(outSplit)
                splitModule.close()
                outSplits += outSplit
            }

            // 4. Build warnings for the user
            val warnings = buildWarnings(
                dexStats = dexStats,
                nativeStats = nativeStats,
                hasSplits = extraction.splitApks.isNotEmpty()
            )

            val report = ModificationReport(
                originalPackage = originalPackage,
                clonedPackage = clonedPackage,
                rewrittenAuthorities = rewrittenAuthorities,
                rewrittenPermissions = rewrittenPermissions,
                hardcodedDexPackageRefs = dexStats.hardcodedCount,
                signatureIndicators = dexStats.indicators,
                nativeAbisFound = nativeStats.abis,
                nativeLibContainsPackage = nativeStats.containsPackageString,
                abiCompatible = nativeStats.abiCompatible,
                warnings = warnings
            )

            ModificationResult.Success(
                modifiedBaseApk = outBase,
                modifiedSplitApks = outSplits,
                minSdkVersion = minSdk,
                report = report
            )
        } catch (e: Exception) {
            ModificationResult.Failed("APK modification failed: ${e.message}", e)
        }
    }

    private fun rewriteProviderAuthorities(
        providers: List<ResXmlElement>,
        originalPackage: String,
        clonedPackage: String
    ): Int {
        var count = 0
        for (provider in providers) {
            val attr: ResXmlAttribute = provider.searchAttributeByName("authorities") ?: continue
            val current = attr.valueString ?: continue
            val updated = current.split(";").joinToString(";") { auth ->
                when {
                    auth.contains(originalPackage) -> auth.replace(originalPackage, clonedPackage)
                    else -> "$clonedPackage.$auth"
                }
            }
            if (updated != current) {
                attr.setValueAsString(updated)
                count++
            }
        }
        return count
    }

    private fun rewriteCustomPermissions(
        manifestRoot: ResXmlElement?,
        originalPackage: String,
        clonedPackage: String
    ): Int {
        if (manifestRoot == null) return 0
        var count = 0
        val prefix = "$originalPackage."
        val renameMap = mutableMapOf<String, String>()

        // 1. Rename EVERY declared <permission>, <permission-tree>, <permission-group>
        //    so none collide with the original app (even if not prefixed with originalPackage,
        //    e.g. com.naukri.auth.ACCESS_AUTH on naukriApp.appModules.login).
        val declarationTags = listOf("permission", "permission-tree", "permission-group")
        for (tag in declarationTags) {
            val elements = manifestRoot.listElements(tag)
            for (el in elements) {
                val nameAttr = el.searchAttributeByName("name") ?: continue
                val oldValue = nameAttr.valueString ?: continue
                val newValue = if (oldValue.startsWith(prefix)) {
                    "$clonedPackage.${oldValue.removePrefix(prefix)}"
                } else {
                    "$clonedPackage.$oldValue"
                }
                renameMap[oldValue] = newValue
                nameAttr.setValueAsString(newValue)
                count++
            }
        }

        // 2. Update <uses-permission> and <uses-permission-sdk-23> referencing declared permissions
        val usesTags = listOf("uses-permission", "uses-permission-sdk-23")
        for (tag in usesTags) {
            val elements = manifestRoot.listElements(tag)
            for (el in elements) {
                val nameAttr = el.searchAttributeByName("name") ?: continue
                val oldValue = nameAttr.valueString ?: continue
                val newValue = renameMap[oldValue]
                    ?: if (oldValue.startsWith(prefix)) "$clonedPackage.${oldValue.removePrefix(prefix)}" else null
                if (newValue != null) {
                    nameAttr.setValueAsString(newValue)
                    count++
                }
            }
        }

        // 3. Update android:permission="..." on <application> and its components
        if (renameMap.isNotEmpty()) {
            val appElement = manifestRoot.listElements("application").firstOrNull()
            if (appElement != null) {
                appElement.searchAttributeByName("permission")?.let { attr ->
                    renameMap[attr.valueString]?.let { attr.setValueAsString(it) }
                }
                val componentTags = listOf("activity", "activity-alias", "service", "receiver", "provider")
                for (compTag in componentTags) {
                    for (comp in appElement.listElements(compTag)) {
                        comp.searchAttributeByName("permission")?.let { attr ->
                            renameMap[attr.valueString]?.let { attr.setValueAsString(it) }
                        }
                    }
                }
            }
        }

        return count
    }

    private fun stripExistingSignatures(apkModule: ApkModule) {
        apkModule.setApkSignatureBlock(null)
        val zipMap = apkModule.zipEntryMap ?: return
        val toRemove = zipMap.toList()
            .map { it.alias }
            .filter { name ->
                name.startsWith("META-INF/", ignoreCase = true) && (
                    name.endsWith(".SF", ignoreCase = true) ||
                        name.endsWith(".RSA", ignoreCase = true) ||
                        name.endsWith(".DSA", ignoreCase = true) ||
                        name.endsWith(".EC", ignoreCase = true) ||
                        name.equals("META-INF/MANIFEST.MF", ignoreCase = true)
                    )
            }
        toRemove.forEach { zipMap.remove(it) }
    }

    private fun extractMinSdk(manifestRoot: ResXmlElement?): Int {
        if (manifestRoot == null) return 31
        val usesSdk = manifestRoot.listElements("uses-sdk").firstOrNull() ?: return 31
        val minSdkAttr = usesSdk.searchAttributeByName("minSdkVersion") ?: return 31
        return minSdkAttr.data.takeIf { it in 1..40 } ?: 31
    }

    private data class DexScanStats(
        val hardcodedCount: Int,
        val indicators: List<String>
    )

    private fun scanDexFiles(apkModule: ApkModule, originalPackage: String): DexScanStats {
        val indicators = linkedSetOf<String>()
        var hardcodedCount = 0

        val pkgDot = originalPackage.toByteArray(Charsets.UTF_8)
        val pkgSlash = originalPackage.replace('.', '/').toByteArray(Charsets.UTF_8)

        val checks = listOf(
            "Play Integrity API" to "com/google/android/play/core/integrity".toByteArray(),
            "SafetyNet Attestation" to "com/google/android/gms/safetynet".toByteArray(),
            "Firebase SDK" to "com/google/firebase/".toByteArray(),
            "Signature check (GET_SIGNING_CERTIFICATES)" to "GET_SIGNING_CERTIFICATES".toByteArray(),
            "Legacy signature check (GET_SIGNATURES)" to "GET_SIGNATURES".toByteArray(),
            "OkHttp CertificatePinner" to "CertificatePinner".toByteArray()
        )

        for (dex in apkModule.listDexFiles()) {
            val baos = ByteArrayOutputStream()
            dex.write(baos)
            val bytes = baos.toByteArray()

            hardcodedCount += countOccurrences(bytes, pkgDot, limit = 50)
            hardcodedCount += countOccurrences(bytes, pkgSlash, limit = 50)

            for ((label, pattern) in checks) {
                if (label !in indicators && indexOfBytes(bytes, pattern) >= 0) {
                    indicators += label
                }
            }
        }
        return DexScanStats(hardcodedCount, indicators.toList())
    }

    private data class NativeScanStats(
        val abis: List<String>,
        val containsPackageString: Boolean,
        val abiCompatible: Boolean
    )

    private fun scanNativeLibs(apkModule: ApkModule, originalPackage: String): NativeScanStats {
        val abis = linkedSetOf<String>()
        var containsPkg = false
        val pkgBytes = originalPackage.toByteArray(Charsets.UTF_8)

        for (lib in apkModule.listNativeLibraryFiles()) {
            // Path format: lib/<abi>/<name>.so
            val parts = lib.alias.split("/")
            if (parts.size >= 3 && parts[0] == "lib") {
                abis += parts[1]
            }
            if (!containsPkg) {
                val baos = ByteArrayOutputStream()
                lib.write(baos)
                if (indexOfBytes(baos.toByteArray(), pkgBytes) >= 0) {
                    containsPkg = true
                }
            }
        }

        val deviceAbis = Build.SUPPORTED_ABIS.toSet()
        val compatible = abis.isEmpty() || abis.any { it in deviceAbis }
        return NativeScanStats(abis.toList().sorted(), containsPkg, compatible)
    }

    private fun buildWarnings(
        dexStats: DexScanStats,
        nativeStats: NativeScanStats,
        hasSplits: Boolean
    ): List<String> {
        val warnings = mutableListOf<String>()
        if (dexStats.hardcodedCount > 0) {
            warnings += "Found ${dexStats.hardcodedCount}+ hardcoded package references in DEX bytecode. " +
                    "Changing the manifest alone will not rewrite compiled Java/Kotlin strings."
        }
        if (dexStats.indicators.isNotEmpty()) {
            warnings += "Detected identity/integrity checks: ${dexStats.indicators.joinToString(", ")}."
        }
        if (nativeStats.containsPackageString) {
            warnings += "Native .so library contains hardcoded original package name strings."
        }
        if (!nativeStats.abiCompatible) {
            warnings += "Native library ABIs (${nativeStats.abis.joinToString()}) may not match " +
                    "this device (${Build.SUPPORTED_ABIS.joinToString()})."
        }
        if (hasSplits) {
            warnings += "Split APK bundle: all splits were updated with the cloned package ID."
        }
        return warnings
    }

    private fun countOccurrences(haystack: ByteArray, needle: ByteArray, limit: Int): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return 0
        var count = 0
        var idx = 0
        while (count < limit) {
            val found = indexOfBytes(haystack, needle, idx)
            if (found < 0) break
            count++
            idx = found + needle.size
        }
        return count
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, startFrom: Int = 0): Int {
        if (needle.isEmpty()) return -1
        val max = haystack.size - needle.size
        outer@ for (i in startFrom..max) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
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
}
