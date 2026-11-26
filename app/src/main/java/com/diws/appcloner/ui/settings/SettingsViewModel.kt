package com.diws.appcloner.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.diws.appcloner.core.apk.ApkExtractor
import com.diws.appcloner.core.signer.ApkSignerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class SettingsUiState(
    val keystoreInfo: ApkSignerManager.KeystoreInfo? = null,
    val workDirPath: String = "",
    val workDirBytes: Long = 0L,
    val isBusy: Boolean = false
)

class SettingsViewModel(context: Context) : ViewModel() {

    private val signer = ApkSignerManager(context.applicationContext)
    private val extractor = ApkExtractor(context.applicationContext)

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val info = signer.ensureKeystore()
            val workDir = extractor.getWorkRootDir()
            val size = withContext(Dispatchers.IO) { dirSize(workDir) }
            _uiState.update {
                it.copy(
                    keystoreInfo = info,
                    workDirPath = workDir.absolutePath,
                    workDirBytes = size,
                    isBusy = false
                )
            }
        }
    }

    fun regenerateKey() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val info = signer.regenerateKeystore()
            _uiState.update { it.copy(keystoreInfo = info, isBusy = false) }
        }
    }

    fun clearWorkCache() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val workDir = extractor.getWorkRootDir()
            withContext(Dispatchers.IO) {
                workDir.listFiles()?.forEach { it.deleteRecursively() }
            }
            val size = withContext(Dispatchers.IO) { dirSize(workDir) }
            _uiState.update { it.copy(workDirBytes = size, isBusy = false) }
        }
    }

    private fun dirSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SettingsViewModel(context) as T
    }
}
