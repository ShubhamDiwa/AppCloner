package com.diws.appcloner.data.repository

import android.content.Context
import com.diws.appcloner.core.scanner.AppScanner
import com.diws.appcloner.data.model.AppDetail
import com.diws.appcloner.data.model.InstalledApp

/**
 * Repository that wraps [AppScanner].
 *
 * Phase 2: delegates all PackageManager work to AppScanner.
 * Future phases will add caching (in-memory LRU) here if needed.
 */
class AppRepository(context: Context) {

    private val scanner = AppScanner(context)

    /** Returns all installed apps (excluding our own package). */
    suspend fun getInstalledApps(): List<InstalledApp> = scanner.scanInstalledApps()

    /** Returns full detail for one package, or null if not found. */
    suspend fun getAppDetail(packageName: String): AppDetail? = scanner.getAppDetail(packageName)
}

