package com.diws.appcloner.core.modifier

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.reandroid.apk.ApkModule
import com.reandroid.apk.ResFile
import com.reandroid.archive.ByteInputSource
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Draws a small, high-contrast parallel-lines ("||") clone badge onto the
 * cloned app's launcher icons inside the APK so it is visually distinct
 * from the original app on the home screen and app drawer.
 */
object IconBadger {

    /**
     * Badges launcher icons referenced by `android:icon` and `android:roundIcon`
     * in [apkModule]. Never throws — returns the count of badged icon files.
     */
    fun badgeLauncherIcons(apkModule: ApkModule): Int {
        return try {
            val manifest = apkModule.androidManifest ?: return 0
            val targetIds = listOf(manifest.iconResourceId, manifest.roundIconResourceId)
                .filter { it != 0 }
                .distinct()
            if (targetIds.isEmpty()) return 0

            val allResFiles = apkModule.listResFiles()
            var badgedCount = 0

            for (resId in targetIds) {
                val matching = allResFiles.filter { rf ->
                    rf.entryList.any { it.resourceId == resId }
                }
                val rasterFiles = matching.filter { isRasterPath(it.filePath) }
                val xmlFiles = matching.filter { it.filePath.endsWith(".xml", ignoreCase = true) }

                if (rasterFiles.isNotEmpty()) {
                    for (rf in rasterFiles) {
                        if (badgeResFile(apkModule, rf, adaptiveInset = false)) {
                            badgedCount++
                        }
                    }
                    // Remove anydpi-v26 adaptive XMLs when raster fallbacks exist so
                    // the launcher displays our badged PNG/WebP icon.
                    for (xf in xmlFiles) {
                        apkModule.removeResFile(xf.filePath)
                    }
                } else if (xmlFiles.isNotEmpty()) {
                    // Pure adaptive-icon app with no fallback PNGs: try badging <foreground>
                    for (xf in xmlFiles) {
                        badgedCount += tryBadgeAdaptiveForeground(apkModule, xf, allResFiles)
                    }
                }
            }
            badgedCount
        } catch (_: Exception) {
            0
        }
    }

    /**
     * For density split APKs (e.g. `split_config.xxhdpi.apk`) which do not
     * contain `resources.arsc`, badge any raster `ic_launcher*` files directly.
     */
    fun badgeSplitIcons(splitModule: ApkModule): Int {
        return try {
            val zipMap = splitModule.zipEntryMap ?: return 0
            var count = 0
            for (entry in zipMap.toList()) {
                val path = entry.alias
                if (isRasterPath(path) &&
                    (path.contains("ic_launcher", ignoreCase = true) ||
                        path.contains("app_icon", ignoreCase = true))
                ) {
                    val baos = ByteArrayOutputStream()
                    entry.write(baos)
                    val decoded = BitmapFactory.decodeByteArray(baos.toByteArray(), 0, baos.size())
                        ?: continue
                    val mutable = decoded.copy(Bitmap.Config.ARGB_8888, true)
                    decoded.recycle()
                    val isFg = path.contains("foreground", ignoreCase = true)
                    drawParallelLinesBadge(mutable, adaptiveInset = isFg)
                    val out = ByteArrayOutputStream()
                    mutable.compress(Bitmap.CompressFormat.PNG, 100, out)
                    mutable.recycle()
                    zipMap.add(ByteInputSource(out.toByteArray(), path))
                    count++
                }
            }
            count
        } catch (_: Exception) {
            0
        }
    }

    private fun tryBadgeAdaptiveForeground(
        apkModule: ApkModule,
        adaptiveXmlFile: ResFile,
        allResFiles: List<ResFile>
    ): Int {
        return try {
            val baos = ByteArrayOutputStream()
            adaptiveXmlFile.inputSource.write(baos)
            val doc = ResXmlDocument()
            doc.readBytes(ByteArrayInputStream(baos.toByteArray()))
            val fgElement = doc.documentElement?.listElements("foreground")?.firstOrNull()
                ?: return 0
            val drawableAttr = fgElement.searchAttributeByName("drawable") ?: return 0
            val fgResId = drawableAttr.data
            if (fgResId == 0) return 0

            val fgRasterFiles = allResFiles.filter { rf ->
                isRasterPath(rf.filePath) && rf.entryList.any { it.resourceId == fgResId }
            }
            var count = 0
            for (rf in fgRasterFiles) {
                if (badgeResFile(apkModule, rf, adaptiveInset = true)) {
                    count++
                }
            }
            count
        } catch (_: Exception) {
            0
        }
    }

    private fun badgeResFile(
        apkModule: ApkModule,
        resFile: ResFile,
        adaptiveInset: Boolean
    ): Boolean {
        return try {
            val baos = ByteArrayOutputStream()
            resFile.inputSource.write(baos)
            val rawBytes = baos.toByteArray()
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return false

            val mutable = decoded.copy(Bitmap.Config.ARGB_8888, true)
            decoded.recycle()

            drawParallelLinesBadge(mutable, adaptiveInset)

            val out = ByteArrayOutputStream()
            mutable.compress(Bitmap.CompressFormat.PNG, 100, out)
            mutable.recycle()

            apkModule.zipEntryMap.add(ByteInputSource(out.toByteArray(), resFile.filePath))
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Draws a circular blue badge with a white border and two crisp white
     * vertical parallel lines ("||") in the bottom-right corner.
     */
    private fun drawParallelLinesBadge(bitmap: Bitmap, adaptiveInset: Boolean) {
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val size = min(w, h)

        val radius = size * (if (adaptiveInset) 0.14f else 0.19f)
        // Adaptive icons are masked to the inner 66% safe zone, so pull the badge inward
        val margin = size * (if (adaptiveInset) 0.22f else 0.05f)
        val cx = w - margin - radius
        val cy = h - margin - radius

        // 1. White outer ring for contrast on any background
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, borderPaint)

        // 2. Blue badge fill
        val innerRadius = radius * 0.84f
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1565C0")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, innerRadius, fillPaint)

        // 3. Two parallel vertical lines ("||") inside the badge
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = (innerRadius * 0.26f).coerceAtLeast(1.5f)
            strokeCap = Paint.Cap.ROUND
        }
        val lineOffset = innerRadius * 0.30f
        val halfHeight = innerRadius * 0.45f
        canvas.drawLine(cx - lineOffset, cy - halfHeight, cx - lineOffset, cy + halfHeight, linePaint)
        canvas.drawLine(cx + lineOffset, cy - halfHeight, cx + lineOffset, cy + halfHeight, linePaint)
    }

    private fun isRasterPath(path: String): Boolean {
        val lower = path.lowercase()
        return lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".jpg")
    }
}
