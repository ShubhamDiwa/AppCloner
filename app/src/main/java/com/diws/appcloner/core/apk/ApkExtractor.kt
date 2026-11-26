package com.diws.appcloner.core.apk

import android.content.Context
import android.os.StatFs
import com.diws.appcloner.data.model.AppDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Phase 3: Extracts base and split APKs from the system's read-accessible
 * [ApplicationInfo.publicSourceDir] and [ApplicationInfo.splitPublicSourceDirs]
 * into app-specific external storage.
 *
 * No storage permissions are required on Android 12+ because we write strictly
 * to [Context.getExternalFilesDir].
 */
class ApkExtractor(private val context: Context) {

    data class ExtractedSplit(
        val name: String,
        val file: File
    )

    data class ExtractionProgress(
        val currentFileName: String,
        val fileIndex: Int,
        val totalFiles: Int,
        val bytesCopied: Long,
        val totalBytes: Long
    ) {
        val fraction: Float
            get() = if (totalBytes > 0L) (bytesCopied.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }

    sealed interface ExtractionResult {
        data class Success(
            val workDir: File,
            val baseApk: File,
            val splitApks: List<ExtractedSplit>,
            val totalBytes: Long
        ) : ExtractionResult

        data class Failed(
            val reason: String,
            val cause: Throwable? = null
        ) : ExtractionResult
    }

    /**
     * Returns the root workspace directory for all cloning operations.
     */
    fun getWorkRootDir(): File {
        val root = context.getExternalFilesDir("cloner_work") ?: File(context.filesDir, "cloner_work")
        if (!root.exists()) root.mkdirs()
        return root
    }

    /**
     * Copies the base APK and any split APKs for [detail] into a clean workspace directory.
     */
    suspend fun extract(
        detail: AppDetail,
        onProgress: (ExtractionProgress) -> Unit = {}
    ): ExtractionResult = withContext(Dispatchers.IO) {
        try {
            val baseSource = File(detail.baseApkPath)
            if (!baseSource.exists() || !baseSource.canRead()) {
                return@withContext ExtractionResult.Failed(
                    "Base APK is not readable at ${detail.baseApkPath}. " +
                            "Some vendor/system apps restrict APK read access."
                )
            }

            val splitSources = detail.splits.map { split ->
                val f = File(split.path)
                if (!f.exists() || !f.canRead()) {
                    return@withContext ExtractionResult.Failed(
                        "Split APK '${split.name}' is not readable at ${split.path}."
                    )
                }
                split.name to f
            }

            val totalBytes = baseSource.length() + splitSources.sumOf { it.second.length() }
            if (totalBytes <= 0L) {
                return@withContext ExtractionResult.Failed("APK size reported as 0 bytes.")
            }

            val workRoot = getWorkRootDir()
            val availableBytes = getAvailableBytes(workRoot)
            // Reserve ~3x APK size for extracted + modified + signed copies
            val requiredBytes = totalBytes * 3L
            if (availableBytes < requiredBytes) {
                return@withContext ExtractionResult.Failed(
                    "Insufficient storage space. Need ~${requiredBytes / (1024 * 1024)} MB, " +
                            "available: ${availableBytes / (1024 * 1024)} MB."
                )
            }

            val appWorkDir = File(workRoot, detail.packageName)
            val extractedDir = File(appWorkDir, "extracted")
            if (extractedDir.exists()) extractedDir.deleteRecursively()
            extractedDir.mkdirs()

            val totalFiles = 1 + splitSources.size
            var bytesCopiedSoFar = 0L

            // 1. Copy base.apk
            val destBase = File(extractedDir, "base.apk")
            bytesCopiedSoFar = copyWithProgress(
                source = baseSource,
                dest = destBase,
                fileName = "base.apk",
                fileIndex = 1,
                totalFiles = totalFiles,
                bytesBeforeFile = bytesCopiedSoFar,
                totalBytes = totalBytes,
                onProgress = onProgress
            )

            // 2. Copy each split APK
            val extractedSplits = mutableListOf<ExtractedSplit>()
            splitSources.forEachIndexed { idx, (splitName, sourceFile) ->
                val safeName = splitName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val fileName = "split_$safeName.apk"
                val destSplit = File(extractedDir, fileName)
                bytesCopiedSoFar = copyWithProgress(
                    source = sourceFile,
                    dest = destSplit,
                    fileName = fileName,
                    fileIndex = idx + 2,
                    totalFiles = totalFiles,
                    bytesBeforeFile = bytesCopiedSoFar,
                    totalBytes = totalBytes,
                    onProgress = onProgress
                )
                extractedSplits += ExtractedSplit(name = splitName, file = destSplit)
            }

            ExtractionResult.Success(
                workDir = appWorkDir,
                baseApk = destBase,
                splitApks = extractedSplits,
                totalBytes = totalBytes
            )
        } catch (e: Exception) {
            ExtractionResult.Failed("Extraction error: ${e.message}", e)
        }
    }

    private suspend fun copyWithProgress(
        source: File,
        dest: File,
        fileName: String,
        fileIndex: Int,
        totalFiles: Int,
        bytesBeforeFile: Long,
        totalBytes: Long,
        onProgress: (ExtractionProgress) -> Unit
    ): Long {
        var copiedInFile = 0L
        val buffer = ByteArray(64 * 1024)
        var lastReportTime = 0L

        FileInputStream(source).use { input ->
            FileOutputStream(dest).use { output ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    copiedInFile += read

                    val now = System.currentTimeMillis()
                    if (now - lastReportTime >= 60L) {
                        lastReportTime = now
                        onProgress(
                            ExtractionProgress(
                                currentFileName = fileName,
                                fileIndex = fileIndex,
                                totalFiles = totalFiles,
                                bytesCopied = bytesBeforeFile + copiedInFile,
                                totalBytes = totalBytes
                            )
                        )
                    }
                }
            }
        }

        val totalAfter = bytesBeforeFile + copiedInFile
        onProgress(
            ExtractionProgress(
                currentFileName = fileName,
                fileIndex = fileIndex,
                totalFiles = totalFiles,
                bytesCopied = totalAfter,
                totalBytes = totalBytes
            )
        )
        return totalAfter
    }

    private fun getAvailableBytes(dir: File): Long {
        val stat = StatFs(dir.absolutePath)
        return stat.availableBlocksLong * stat.blockSizeLong
    }
}
