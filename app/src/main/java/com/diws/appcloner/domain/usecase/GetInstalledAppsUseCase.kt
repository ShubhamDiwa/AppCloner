package com.diws.appcloner.domain.usecase

import com.diws.appcloner.data.model.InstalledApp
import com.diws.appcloner.data.repository.AppRepository

/**
 * Use case that returns a sorted, filtered list of installed apps.
 *
 * Lives in the domain layer so ViewModels don't need to know
 * about PackageManager or IO dispatchers.
 *
 * Sorting is applied here rather than in the ViewModel so it can
 * be unit-tested without Android dependencies.
 */
class GetInstalledAppsUseCase(private val repository: AppRepository) {

    /**
     * @param sortOrder  How to order the result list.
     * @param showSystem Whether to include FLAG_SYSTEM apps.
     */
    suspend operator fun invoke(
        sortOrder: SortOrder = SortOrder.NAME_ASC,
        showSystem: Boolean = false
    ): List<InstalledApp> {
        val all = repository.getInstalledApps()

        val filtered = if (showSystem) all else all.filter { !it.isSystemApp }

        return when (sortOrder) {
            SortOrder.NAME_ASC -> filtered.sortedBy { it.appName.lowercase() }
            SortOrder.NAME_DESC -> filtered.sortedByDescending { it.appName.lowercase() }
            SortOrder.SIZE_DESC -> filtered.sortedByDescending { it.totalApkBytes }
            SortOrder.SIZE_ASC -> filtered.sortedBy { it.totalApkBytes }
            SortOrder.INSTALL_DATE_DESC -> filtered.sortedByDescending { it.firstInstallTime }
            SortOrder.INSTALL_DATE_ASC -> filtered.sortedBy { it.firstInstallTime }
            SortOrder.UPDATE_DATE_DESC -> filtered.sortedByDescending { it.lastUpdateTime }
        }
    }
}

enum class SortOrder(val label: String) {
    NAME_ASC("Name A→Z"),
    NAME_DESC("Name Z→A"),
    SIZE_DESC("Largest first"),
    SIZE_ASC("Smallest first"),
    INSTALL_DATE_DESC("Newest install"),
    INSTALL_DATE_ASC("Oldest install"),
    UPDATE_DATE_DESC("Recently updated")
}
