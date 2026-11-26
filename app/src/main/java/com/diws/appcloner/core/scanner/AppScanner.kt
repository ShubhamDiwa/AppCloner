package com.diws.appcloner.core.scanner

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.diws.appcloner.data.model.AppDetail
import com.diws.appcloner.data.model.InstalledApp
import com.diws.appcloner.data.model.InstallSource
import com.diws.appcloner.data.model.SplitApkInfo
import com.diws.appcloner.data.model.SplitType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Core scanner that talks directly to Android's [PackageManager].
 *
 * This is the single source of truth for all PackageManager queries.
 * Both [AppRepository] (list) and [AppDetailRepository] (detail) delegate here.
 *
 * All public methods are suspending and run on [Dispatchers.IO].
 */
class AppScanner(private val context: Context) {

    private val pm: PackageManager = context.packageManager

    // ── List scan ────────────────────────────────────────────────────

    /**
     * Returns every installed package except our own as [InstalledApp].
     * Icon is NOT loaded here — Coil fetches it lazily in the UI.
     */
    suspend fun scanInstalledApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pkgInfoList = getPackageInfoList()

        pkgInfoList.mapNotNull { pkgInfo ->
            if (pkgInfo.packageName == context.packageName) return@mapNotNull null
            val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null

            val baseApk = File(appInfo.publicSourceDir)
            val baseBytes = if (baseApk.canRead()) baseApk.length() else 0L

            val splits = pkgInfo.splitNames
            val splitDirs = appInfo.splitPublicSourceDirs ?: emptyArray()
            val splitBytes = splitDirs.sumOf { path ->
                val f = File(path)
                if (f.canRead()) f.length() else 0L
            }

            InstalledApp(
                packageName = pkgInfo.packageName,
                appName = pm.getApplicationLabel(appInfo).toString(),
                versionName = pkgInfo.versionName ?: "unknown",
                versionCode = pkgInfo.longVersionCode,
                totalApkBytes = baseBytes + splitBytes,
                splitCount = splits?.size ?: 0,
                hasMultipleApks = !splits.isNullOrEmpty(),
                installSource = resolveInstallSource(pkgInfo.packageName, appInfo),
                isSystemApp = appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                hasNativeLibs = hasNativeLibraries(appInfo),
                firstInstallTime = pkgInfo.firstInstallTime,
                lastUpdateTime = pkgInfo.lastUpdateTime,
                icon = null
            )
        }
    }

    // ── Detail scan ──────────────────────────────────────────────────

    /**
     * Returns full [AppDetail] for a single package.
     * More expensive than [scanInstalledApps] — do not call in a loop.
     */
    suspend fun getAppDetail(packageName: String): AppDetail? = withContext(Dispatchers.IO) {
        val pkgInfo = try {
            getPackageInfo(packageName)
        } catch (e: PackageManager.NameNotFoundException) {
            return@withContext null
        }

        val appInfo = pkgInfo.applicationInfo ?: return@withContext null

        // ── Base APK ─────────────────────────────────────────────────
        val baseFile = File(appInfo.publicSourceDir)
        val baseBytes = if (baseFile.canRead()) baseFile.length() else 0L

        // ── Split APKs ───────────────────────────────────────────────
        val splitNames = pkgInfo.splitNames ?: emptyArray()
        val splitDirs = appInfo.splitPublicSourceDirs ?: emptyArray()
        val splits = splitNames.zip(splitDirs.toList()).map { (name, path) ->
            val f = File(path)
            SplitApkInfo(
                name = name,
                path = path,
                sizeBytes = if (f.canRead()) f.length() else 0L,
                splitType = classifySplit(name)
            )
        }

        // ── Native libs ──────────────────────────────────────────────
        val hasNative = hasNativeLibraries(appInfo)
        val abiList = resolveAbiList(appInfo, splits)

        // ── Compatibility ────────────────────────────────────────────
        val compatibility = CompatibilityAnalyzer.analyze(
            pkgInfo = pkgInfo,
            appInfo = appInfo,
            splits = splits,
            hasNativeLibs = hasNative,
            installSource = resolveInstallSource(packageName, appInfo)
        )

        AppDetail(
            packageName = packageName,
            appName = pm.getApplicationLabel(appInfo).toString(),
            versionName = pkgInfo.versionName ?: "unknown",
            versionCode = pkgInfo.longVersionCode,
            baseApkPath = appInfo.publicSourceDir,
            baseApkBytes = baseBytes,
            splits = splits,
            installSource = resolveInstallSource(packageName, appInfo),
            isSystemApp = appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            firstInstallTime = pkgInfo.firstInstallTime,
            lastUpdateTime = pkgInfo.lastUpdateTime,
            hasNativeLibs = hasNative,
            abiList = abiList,
            compatibility = compatibility,
            icon = null
        )
    }

    // ── Private helpers ──────────────────────────────────────────────

    private fun getPackageInfoList(): List<PackageInfo> {
        val flags = (PackageManager.GET_META_DATA).toLong()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(PackageManager.GET_META_DATA)
        }
    }

    private fun getPackageInfo(packageName: String): PackageInfo {
        val flags = (PackageManager.GET_META_DATA or
                PackageManager.GET_SIGNING_CERTIFICATES).toLong()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName,
                PackageManager.GET_META_DATA or PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }

    private fun resolveInstallSource(packageName: String, appInfo: ApplicationInfo): InstallSource {
        if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) return InstallSource.SYSTEM

        return try {
            // API 30+ gives richer install source info
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val info = pm.getInstallSourceInfo(packageName)
                when (info.installingPackageName) {
                    "com.android.vending" -> InstallSource.PLAY_STORE
                    "com.sec.android.app.samsungapps" -> InstallSource.SAMSUNG_GALAXY_STORE
                    "com.amazon.venezia" -> InstallSource.AMAZON_APPSTORE
                    null -> InstallSource.SIDELOADED
                    else -> InstallSource.UNKNOWN
                }
            } else {
                @Suppress("DEPRECATION")
                when (pm.getInstallerPackageName(packageName)) {
                    "com.android.vending" -> InstallSource.PLAY_STORE
                    "com.sec.android.app.samsungapps" -> InstallSource.SAMSUNG_GALAXY_STORE
                    "com.amazon.venezia" -> InstallSource.AMAZON_APPSTORE
                    null -> InstallSource.SIDELOADED
                    else -> InstallSource.UNKNOWN
                }
            }
        } catch (e: Exception) {
            InstallSource.UNKNOWN
        }
    }

    private fun hasNativeLibraries(appInfo: ApplicationInfo): Boolean {
        // nativeLibraryDir points to the extracted .so directory;
        // if the app has no native libs the directory is either null or empty.
        val nativeDir = appInfo.nativeLibraryDir ?: return false
        val dir = File(nativeDir)
        return dir.exists() && (dir.listFiles()?.isNotEmpty() == true)
    }

    /**
     * Builds a list of CPU ABIs this app supports.
     *
     * We check the native lib dir name (which the system picks to match the
     * device ABI) and cross-reference with common split APK naming conventions.
     */
    private fun resolveAbiList(
        appInfo: ApplicationInfo,
        splits: List<SplitApkInfo>
    ): List<String> {
        val abis = mutableSetOf<String>()

        // 1. The nativeLibraryDir path usually contains the ABI, e.g.
        //    /data/app/<pkg>/lib/arm64
        appInfo.nativeLibraryDir?.let { dir ->
            val abiFromPath = File(dir).name  // "arm64", "arm", "x86", "x86_64"
            if (abiFromPath.isNotEmpty()) abis.add(normaliseAbi(abiFromPath))
        }

        // 2. Config splits reveal which ABIs the app was built for
        splits
            .filter { it.splitType == SplitType.CONFIG_ABI }
            .forEach { split ->
                // split name: "config.arm64_v8a" → "arm64-v8a"
                val abi = split.name.removePrefix("config.").replace('_', '-')
                if (abi.isNotEmpty()) abis.add(abi)
            }

        return abis.toList().sorted()
    }

    private fun normaliseAbi(raw: String): String = when (raw) {
        "arm64" -> "arm64-v8a"
        "arm" -> "armeabi-v7a"
        "x86_64" -> "x86_64"
        "x86" -> "x86"
        else -> raw
    }

    private fun classifySplit(name: String): SplitType = when {
        name.startsWith("config.arm") ||
                name.startsWith("config.x86") ||
                name.startsWith("config.mips") -> SplitType.CONFIG_ABI

        name.startsWith("config.") && DENSITY_QUALIFIERS.any { name.contains(it) }
        -> SplitType.CONFIG_DENSITY

        name.startsWith("config.") && name.length == "config.xx".length
        -> SplitType.CONFIG_LANGUAGE   // language codes are 2 chars

        name.startsWith("config.") -> SplitType.CONFIG_LANGUAGE

        else -> SplitType.FEATURE
    }

    companion object {
        private val DENSITY_QUALIFIERS = listOf(
            "ldpi", "mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi", "tvdpi", "anydpi"
        )
    }
}
