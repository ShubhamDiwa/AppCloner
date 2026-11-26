package com.diws.appcloner.ui.clonedapps

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.diws.appcloner.data.db.AppClonerDatabase
import com.diws.appcloner.data.model.CloneRecord
import com.diws.appcloner.data.repository.CloneRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ClonedAppsViewModel(
    private val context: Context,
    private val repository: CloneRepository
) : ViewModel() {

    val clones: StateFlow<List<CloneRecord>> = repository
        .observeClones()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Launch the cloned app via its package name.
     * Returns false if the app is not installed (e.g. the user uninstalled it manually).
     */
    fun launchClone(packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /** Removes the clone record from our local database.
     *  Does NOT uninstall the APK — that will be a separate action in Phase 7. */
    fun deleteClone(id: Int) {
        viewModelScope.launch {
            repository.deleteClone(id)
        }
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val db = AppClonerDatabase.getInstance(context)
            return ClonedAppsViewModel(context, CloneRepository(db.cloneRecordDao())) as T
        }
    }
}
