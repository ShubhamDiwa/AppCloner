package com.diws.appcloner.ui.cloning

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.diws.appcloner.core.apk.ApkExtractor
import com.diws.appcloner.core.installer.ApkInstaller
import com.diws.appcloner.core.modifier.ApkModifier
import com.diws.appcloner.core.signer.ApkSignerManager
import com.diws.appcloner.data.db.AppClonerDatabase
import com.diws.appcloner.data.model.AppDetail
import com.diws.appcloner.data.model.CloneRecord
import com.diws.appcloner.data.model.CloneStatus
import com.diws.appcloner.data.repository.AppRepository
import com.diws.appcloner.data.repository.CloneRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class StepState { PENDING, IN_PROGRESS, DONE, FAILED }

data class CloningUiState(
    val originalPackage: String = "",
    val appName: String = "",
    val clonedPackage: String = "",
    val extractState: StepState = StepState.PENDING,
    val modifyState: StepState = StepState.PENDING,
    val signState: StepState = StepState.PENDING,
    val installState: StepState = StepState.PENDING,
    val extractProgress: Float = 0f,
    val statusDetail: String = "Preparing cloning pipeline…",
    val errorMessage: String? = null,
    val modificationReport: ApkModifier.ModificationReport? = null,
    val signingVerification: ApkSignerManager.SigningVerification? = null,
    val needsInstallPermission: Boolean = false,
    val pendingUserActionIntent: Intent? = null,
    val isFinished: Boolean = false,
    val originalUntouched: Boolean = true
)

class CloningViewModel(
    private val packageName: String,
    private val context: Context,
    private val appRepository: AppRepository,
    private val cloneRepository: CloneRepository
) : ViewModel() {

    private val extractor = ApkExtractor(context)
    private val modifier = ApkModifier(context)
    private val signer = ApkSignerManager(context)
    private val installer = ApkInstaller(context)

    private val _uiState = MutableStateFlow(CloningUiState(originalPackage = packageName))
    val uiState: StateFlow<CloningUiState> = _uiState

    private var currentRecordId: Int = 0
    private var lastSignedApks: List<File> = emptyList()
    private var lastAppDetail: AppDetail? = null

    init {
        observeInstaller()
        startPipeline()
    }

    private fun observeInstaller() {
        viewModelScope.launch {
            installer.installState.collect { state ->
                when (state) {
                    is ApkInstaller.InstallState.Idle -> Unit
                    is ApkInstaller.InstallState.PermissionRequired -> {
                        _uiState.update {
                            it.copy(
                                installState = StepState.PENDING,
                                needsInstallPermission = true,
                                statusDetail = "Grant 'Install unknown apps' permission to proceed."
                            )
                        }
                    }

                    is ApkInstaller.InstallState.WritingSession -> {
                        _uiState.update {
                            it.copy(
                                installState = StepState.IN_PROGRESS,
                                needsInstallPermission = false,
                                statusDetail = "Staging ${state.fileName} into PackageInstaller…"
                            )
                        }
                    }

                    is ApkInstaller.InstallState.PendingUserAction -> {
                        _uiState.update {
                            it.copy(
                                installState = StepState.IN_PROGRESS,
                                pendingUserActionIntent = state.confirmIntent,
                                statusDetail = "Waiting for user confirmation in system installer…"
                            )
                        }
                    }

                    is ApkInstaller.InstallState.Success -> {
                        updateRecordStatus(CloneStatus.INSTALLED)
                        _uiState.update {
                            it.copy(
                                installState = StepState.DONE,
                                pendingUserActionIntent = null,
                                isFinished = true,
                                originalUntouched = state.originalUntouched,
                                statusDetail = "Cloned app installed as ${state.clonedPackage}!"
                            )
                        }
                    }

                    is ApkInstaller.InstallState.Failed -> {
                        updateRecordStatus(CloneStatus.FAILED)
                        _uiState.update {
                            it.copy(
                                installState = StepState.FAILED,
                                pendingUserActionIntent = null,
                                errorMessage = state.message,
                                statusDetail = "Installation failed."
                            )
                        }
                    }
                }
            }
        }
    }

    fun startPipeline() {
        viewModelScope.launch {
            installer.reset()
            _uiState.value = CloningUiState(
                originalPackage = packageName,
                extractState = StepState.IN_PROGRESS,
                statusDetail = "Inspecting target application…"
            )

            val detail = appRepository.getAppDetail(packageName)
            if (detail == null) {
                _uiState.update {
                    it.copy(
                        extractState = StepState.FAILED,
                        errorMessage = "Package $packageName is no longer installed."
                    )
                }
                return@launch
            }
            lastAppDetail = detail

            val clonedPkg = modifier.generateUniquePackageName(detail.packageName)
            _uiState.update {
                it.copy(
                    appName = detail.appName,
                    clonedPackage = clonedPkg
                )
            }

            currentRecordId = cloneRepository.insertClone(
                CloneRecord(
                    originalPackage = detail.packageName,
                    originalAppName = detail.appName,
                    clonedPackage = clonedPkg,
                    status = CloneStatus.EXTRACTING.name
                )
            ).toInt()

            // ── Phase 3: Extract ─────────────────────────────────────
            val extraction = extractor.extract(detail) { progress ->
                _uiState.update {
                    it.copy(
                        extractProgress = progress.fraction,
                        statusDetail = "Extracting ${progress.currentFileName} " +
                            "(${progress.fileIndex}/${progress.totalFiles})…"
                    )
                }
            }

            if (extraction is ApkExtractor.ExtractionResult.Failed) {
                updateRecordStatus(CloneStatus.FAILED)
                _uiState.update {
                    it.copy(
                        extractState = StepState.FAILED,
                        errorMessage = extraction.reason
                    )
                }
                return@launch
            }
            val extracted = extraction as ApkExtractor.ExtractionResult.Success

            _uiState.update {
                it.copy(
                    extractState = StepState.DONE,
                    extractProgress = 1f,
                    modifyState = StepState.IN_PROGRESS,
                    statusDetail = "Modifying package identity…"
                )
            }
            updateRecordStatus(CloneStatus.MODIFYING)

            // ── Phase 4: Modify ──────────────────────────────────────
            val modResult = modifier.modify(
                extraction = extracted,
                originalPackage = detail.packageName,
                clonedPackage = clonedPkg,
                appLabel = detail.appName
            ) { msg ->
                _uiState.update { it.copy(statusDetail = msg) }
            }

            // Clean up raw extracted APKs to save space
            File(extracted.workDir, "extracted").deleteRecursively()

            if (modResult is ApkModifier.ModificationResult.Failed) {
                updateRecordStatus(CloneStatus.FAILED)
                _uiState.update {
                    it.copy(
                        modifyState = StepState.FAILED,
                        errorMessage = modResult.reason
                    )
                }
                return@launch
            }
            val modified = modResult as ApkModifier.ModificationResult.Success

            _uiState.update {
                it.copy(
                    modifyState = StepState.DONE,
                    modificationReport = modified.report,
                    signState = StepState.IN_PROGRESS,
                    statusDetail = "Signing modified APK(s)…"
                )
            }
            updateRecordStatus(CloneStatus.SIGNING)

            // ── Phase 5: Sign & Verify ───────────────────────────────
            val signResult = signer.signAndVerify(
                workDir = extracted.workDir,
                unsignedBaseApk = modified.modifiedBaseApk,
                unsignedSplitApks = modified.modifiedSplitApks,
                minSdkVersion = modified.minSdkVersion,
                originalPackageName = detail.packageName
            ) { msg ->
                _uiState.update { it.copy(statusDetail = msg) }
            }

            // Clean up intermediate unsigned modified APKs
            File(extracted.workDir, "modified").deleteRecursively()

            if (signResult is ApkSignerManager.SigningResult.Failed) {
                updateRecordStatus(CloneStatus.FAILED)
                _uiState.update {
                    it.copy(
                        signState = StepState.FAILED,
                        errorMessage = signResult.reason
                    )
                }
                return@launch
            }
            val signed = signResult as ApkSignerManager.SigningResult.Success
            lastSignedApks = listOf(signed.signedBaseApk) + signed.signedSplitApks

            _uiState.update {
                it.copy(
                    signState = StepState.DONE,
                    signingVerification = signed.verification,
                    installState = StepState.IN_PROGRESS,
                    statusDetail = "Starting PackageInstaller session…"
                )
            }
            updateRecordStatus(CloneStatus.INSTALLING)

            // ── Phase 6: Install ─────────────────────────────────────
            installer.install(
                apkFiles = lastSignedApks,
                clonedPackageName = clonedPkg,
                originalPackageName = detail.packageName
            )
        }
    }

    fun retryInstallAfterPermission() {
        val cloned = _uiState.value.clonedPackage
        val original = _uiState.value.originalPackage
        if (lastSignedApks.isEmpty() || cloned.isBlank()) return
        viewModelScope.launch {
            installer.install(
                apkFiles = lastSignedApks,
                clonedPackageName = cloned,
                originalPackageName = original
            )
        }
    }

    fun getUnknownSourcesIntent(): Intent = installer.createUnknownSourcesSettingsIntent()

    fun consumePendingUserAction() {
        _uiState.update { it.copy(pendingUserActionIntent = null) }
    }

    private suspend fun updateRecordStatus(status: CloneStatus) {
        if (currentRecordId <= 0) return
        val detail = lastAppDetail ?: return
        cloneRepository.updateClone(
            CloneRecord(
                id = currentRecordId,
                originalPackage = detail.packageName,
                originalAppName = detail.appName,
                clonedPackage = _uiState.value.clonedPackage,
                status = status.name
            )
        )
    }

    override fun onCleared() {
        super.onCleared()
        installer.reset()
    }

    class Factory(
        private val packageName: String,
        private val context: Context
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val db = AppClonerDatabase.getInstance(context)
            return CloningViewModel(
                packageName = packageName,
                context = context.applicationContext,
                appRepository = AppRepository(context.applicationContext),
                cloneRepository = CloneRepository(db.cloneRecordDao())
            ) as T
        }
    }
}
