package com.diws.appcloner.ui.details

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.diws.appcloner.data.model.AppDetail
import com.diws.appcloner.data.model.CompatibilityLevel
import com.diws.appcloner.data.model.CompatibilityReason
import com.diws.appcloner.data.model.ReasonType
import com.diws.appcloner.data.model.SplitApkInfo
import com.diws.appcloner.data.model.SplitType
import com.diws.appcloner.ui.home.AppIconModel
import com.diws.appcloner.ui.home.formatBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailScreen(
    packageName: String,
    onBack: () -> Unit,
    onStartCloning: () -> Unit,
    viewModel: AppDetailViewModel = viewModel(
        factory = AppDetailViewModel.Factory(packageName, LocalContext.current)
    )
) {
    val uiState by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("App Details") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    ) { innerPadding ->
        when (val state = uiState) {
            is AppDetailViewModel.UiState.Loading -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(
                            "Analysing app…",
                            modifier = Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            is AppDetailViewModel.UiState.Error -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Icon(Icons.Default.Error, null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp))
                        Text(state.message, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = viewModel::loadDetail) {
                            Icon(Icons.Default.Refresh, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Retry")
                        }
                    }
                }
            }

            is AppDetailViewModel.UiState.Success -> {
                AppDetailContent(
                    detail = state.detail,
                    modifier = Modifier.padding(innerPadding),
                    onStartCloning = onStartCloning
                )
            }
        }
    }
}

@Composable
private fun AppDetailContent(
    detail: AppDetail,
    modifier: Modifier = Modifier,
    onStartCloning: () -> Unit
) {
    val context = LocalContext.current
    val canClone = detail.compatibility.level != CompatibilityLevel.CANNOT_CLONE

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ── Header: icon + name ──────────────────────────────────────
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = rememberAsyncImagePainter(
                    ImageRequest.Builder(context)
                        .data(AppIconModel(context, detail.packageName))
                        .build()
                ),
                contentDescription = "${detail.appName} icon",
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(detail.appName, style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    detail.versionName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ── Package name (copyable) ──────────────────────────────────
        PackageNameRow(packageName = detail.packageName, context = context)

        // ── APK info card ────────────────────────────────────────────
        InfoCard(title = "APK Information") {
            InfoRow("Base APK", formatBytes(detail.baseApkBytes))
            InfoRow("Total size", formatBytes(detail.totalApkBytes))
            InfoRow("Split APKs", if (detail.splits.isEmpty()) "None" else "${detail.splits.size}")
            InfoRow("Version code", detail.versionCode.toString())
            InfoRow("Install source", detail.installSource.name.replace('_', ' ').lowercase()
                .replaceFirstChar { it.uppercase() })
            InfoRow("System app", if (detail.isSystemApp) "Yes" else "No")
            InfoRow("Native libs", if (detail.hasNativeLibs) "Yes" else "No")
            if (detail.abiList.isNotEmpty()) {
                InfoRow("ABIs", detail.abiList.joinToString(", "))
            }
            InfoRow("First installed", formatDate(detail.firstInstallTime))
            InfoRow("Last updated", formatDate(detail.lastUpdateTime))
        }

        // ── Split APK detail ─────────────────────────────────────────
        if (detail.splits.isNotEmpty()) {
            InfoCard(title = "Split APKs (${detail.splits.size})") {
                detail.splits.forEachIndexed { i, split ->
                    if (i > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    SplitApkRow(split)
                }
            }
        }

        // ── APK file paths ───────────────────────────────────────────
        InfoCard(title = "APK Paths") {
            PathRow("Base", detail.baseApkPath)
            detail.splits.forEach { split ->
                PathRow(split.name, split.path)
            }
        }

        // ── Compatibility report ─────────────────────────────────────
        CompatibilityCard(
            level = detail.compatibility.level,
            reasons = detail.compatibility.reasons
        )

        // ── Clone button ─────────────────────────────────────────────
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = onStartCloning,
            enabled = canClone,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Icon(Icons.Default.ContentCopy, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                when (detail.compatibility.level) {
                    CompatibilityLevel.CANNOT_CLONE -> "Cannot Clone This App"
                    CompatibilityLevel.LIKELY_BROKEN -> "Clone"
                    CompatibilityLevel.LIKELY_LIMITED -> "Clone (Some Features May Break)"
                    else -> "Clone This App"
                },
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun PackageNameRow(packageName: String, context: Context) {
    Card(
        elevation = CardDefaults.cardElevation(0.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = packageName,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            IconButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("package_name", packageName))
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(Icons.Default.ContentCopy, "Copy package name",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(elevation = CardDefaults.cardElevation(1.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary)
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.4f))
        Text(value,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(0.6f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PathRow(label: String, path: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            path,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SplitApkRow(split: SplitApkInfo) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(split.name, style = MaterialTheme.typography.bodySmall)
            Text(
                split.splitType.name.lowercase().replace('_', ' '),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            formatBytes(split.sizeBytes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CompatibilityCard(
    level: CompatibilityLevel,
    reasons: List<CompatibilityReason>
) {
    val (containerColor, iconVec, levelLabel) = when (level) {
        CompatibilityLevel.CANNOT_CLONE -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            Icons.Default.Error,
            "Cannot Clone"
        )
        CompatibilityLevel.LIKELY_BROKEN -> Triple(
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
            Icons.Default.Warning,
            "Likely Broken"
        )
        CompatibilityLevel.LIKELY_LIMITED -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            Icons.Default.Warning,
            "Some Features May Break"
        )
        CompatibilityLevel.CLONABLE -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            Icons.Default.CheckCircle,
            "Clonable"
        )
        CompatibilityLevel.UNKNOWN -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            Icons.Default.Info,
            "Unknown"
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(iconVec, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Compatibility: $levelLabel",
                    style = MaterialTheme.typography.titleSmall)
            }

            HorizontalDivider(color = Color.Black.copy(alpha = 0.08f))

            // Group: blockers first, then warnings, then positives
            val (positives, issues) = reasons.partition { isPositive(it.type) }

            if (issues.isNotEmpty()) {
                issues.forEach { reason ->
                    ReasonRow(reason)
                }
            }
            if (positives.isNotEmpty()) {
                if (issues.isNotEmpty()) HorizontalDivider(color = Color.Black.copy(alpha = 0.06f))
                positives.forEach { reason ->
                    ReasonRow(reason)
                }
            }
        }
    }
}

@Composable
private fun ReasonRow(reason: CompatibilityReason) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = if (isPositive(reason.type)) "✓" else "⚠",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = reason.detail,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun isPositive(type: ReasonType) = type in setOf(
    ReasonType.SINGLE_APK,
    ReasonType.NO_NATIVE_LIBS,
    ReasonType.SIDELOADED_SOURCE
)

private fun formatDate(epochMillis: Long): String {
    if (epochMillis == 0L) return "Unknown"
    return SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(epochMillis))
}
