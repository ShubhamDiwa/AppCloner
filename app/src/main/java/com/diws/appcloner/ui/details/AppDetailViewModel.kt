package com.diws.appcloner.ui.details

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.diws.appcloner.data.model.AppDetail
import com.diws.appcloner.data.repository.AppRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for [AppDetailScreen].
 *
 * Loads a full [AppDetail] once, keyed by package name.
 * The UI observes [uiState] and renders accordingly.
 */
class AppDetailViewModel(
    private val packageName: String,
    private val repository: AppRepository
) : ViewModel() {

    sealed interface UiState {
        data object Loading : UiState
        data class Success(val detail: AppDetail) : UiState
        data class Error(val message: String) : UiState
    }

    private val _uiState = MutableStateFlow<UiState>(UiState.Loading)
    val uiState: StateFlow<UiState> = _uiState

    init {
        loadDetail()
    }

    fun loadDetail() {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            try {
                val detail = repository.getAppDetail(packageName)
                _uiState.value = if (detail != null) {
                    UiState.Success(detail)
                } else {
                    UiState.Error("Package not found: $packageName")
                }
            } catch (e: Exception) {
                _uiState.value = UiState.Error("Failed to load app info: ${e.message}")
            }
        }
    }

    class Factory(
        private val packageName: String,
        private val context: Context
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AppDetailViewModel(packageName, AppRepository(context)) as T
    }
}
