package com.diws.appcloner.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.diws.appcloner.data.model.InstalledApp
import com.diws.appcloner.data.repository.AppRepository
import com.diws.appcloner.domain.usecase.GetInstalledAppsUseCase
import com.diws.appcloner.domain.usecase.SortOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel for the Home screen.
 *
 * Phase 2 additions vs Phase 1:
 *  - Delegates to [GetInstalledAppsUseCase] (which calls [AppScanner])
 *  - Exposes [sortOrder] with 7 options (name, size, date)
 *  - [filteredApps] is a 4-way combine: raw list × search × system × sort
 *  - [totalAppCount] and [filteredAppCount] for the status bar
 */
class HomeViewModel(
    private val getInstalledApps: GetInstalledAppsUseCase
) : ViewModel() {

    // ── Internal raw state ───────────────────────────────────────────
    private val _allApps = MutableStateFlow<List<InstalledApp>>(emptyList())
    private val _searchQuery = MutableStateFlow("")
    private val _isLoading = MutableStateFlow(true)
    private val _error = MutableStateFlow<String?>(null)
    private val _showSystemApps = MutableStateFlow(false)
    private val _sortOrder = MutableStateFlow(SortOrder.NAME_ASC)

    // ── Public state ─────────────────────────────────────────────────
    val searchQuery: StateFlow<String> = _searchQuery
    val isLoading: StateFlow<Boolean> = _isLoading
    val error: StateFlow<String?> = _error
    val showSystemApps: StateFlow<Boolean> = _showSystemApps
    val sortOrder: StateFlow<SortOrder> = _sortOrder

    /**
     * Filtered + sorted list that reacts to all four axes reactively.
     * Uses [combine] with four inputs — the lambda fires whenever any input changes.
     */
    val filteredApps: StateFlow<List<InstalledApp>> =
        combine(
            _allApps,
            _searchQuery,
            _showSystemApps,
            _sortOrder
        ) { values ->
            @Suppress("UNCHECKED_CAST")
            val apps = values[0] as List<InstalledApp>
            val query = values[1] as String
            val showSystem = values[2] as Boolean
            val sort = values[3] as SortOrder
            val filtered = apps.filter { app ->
                if (!showSystem && app.isSystemApp) return@filter false
                if (query.isBlank()) return@filter true
                app.appName.contains(query, ignoreCase = true) ||
                        app.packageName.contains(query, ignoreCase = true)
            }
            when (sort) {
                SortOrder.NAME_ASC -> filtered.sortedBy { it.appName.lowercase() }
                SortOrder.NAME_DESC -> filtered.sortedByDescending { it.appName.lowercase() }
                SortOrder.SIZE_DESC -> filtered.sortedByDescending { it.totalApkBytes }
                SortOrder.SIZE_ASC -> filtered.sortedBy { it.totalApkBytes }
                SortOrder.INSTALL_DATE_DESC -> filtered.sortedByDescending { it.firstInstallTime }
                SortOrder.INSTALL_DATE_ASC -> filtered.sortedBy { it.firstInstallTime }
                SortOrder.UPDATE_DATE_DESC -> filtered.sortedByDescending { it.lastUpdateTime }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val totalAppCount: StateFlow<Int> = _allApps
        .combine(_showSystemApps) { apps, showSystem ->
            if (showSystem) apps.size else apps.count { !it.isSystemApp }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init { loadApps() }

    fun loadApps() {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            try {
                // The use case applies sorting; we re-sort reactively in combine above,
                // so we pass NAME_ASC here just to get all apps unsorted from the cache.
                _allApps.value = getInstalledApps(
                    sortOrder = SortOrder.NAME_ASC,
                    showSystem = true  // include system; filtering is done reactively
                )
            } catch (e: Exception) {
                _error.value = "Failed to load apps: ${e.message}"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun onSearchQueryChanged(query: String) { _searchQuery.value = query }
    fun onToggleSystemApps() { _showSystemApps.value = !_showSystemApps.value }
    fun onSortOrderChanged(order: SortOrder) { _sortOrder.value = order }

    // ── Factory ──────────────────────────────────────────────────────
    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            HomeViewModel(GetInstalledAppsUseCase(AppRepository(context))) as T
    }
}

