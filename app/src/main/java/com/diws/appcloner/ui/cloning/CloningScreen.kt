package com.diws.appcloner.ui.cloning

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.diws.appcloner.core.modifier.ApkModifier
import com.diws.appcloner.core.signer.ApkSignerManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloningScreen(
    packageName: String,
    onBack: () -> Unit,
    onFinished: () -> Unit,
    viewModel: CloningViewModel = viewModel(
        factory = CloningViewModel.Factory(packageName, LocalContext.current)
    )
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    // Automatically launch the system PackageInstaller confirmation dialog
    LaunchedEffect(state.pendingUserActionIntent) {
        val confirmIntent = state.pendingUserActionIntent ?: return@LaunchedEffect
        context.startActivity(confirmIntent)
        viewModel.consumePendingUserAction()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.appName.isNotBlank()) "Cloning ${state.appName}" else "Cloning") },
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ── Package identity summary ─────────────────────────────
            Card(elevation = CardDefaults.cardElevation(1.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "Original: ${state.originalPackage}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                    if (state.clonedPackage.isNotBlank()) {
                        Text(
                            "Clone:    ${state.clonedPackage}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // ── 4-Phase Pipeline ─────────────────────────────────────
            Card(elevation = CardDefaults.cardElevation(1.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    PipelineStep("1. Extract APK files", state.extractState)
                    if (state.extractState == StepState.IN_PROGRESS) {
                        LinearProgressIndicator(
                            progress = { state.extractProgress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    PipelineStep("2. Modify package identity", state.modifyState)
                    PipelineStep("3. Sign & verify APK", state.signState)
                    PipelineStep("4. Install cloned app", state.installState)

                    HorizontalDivider()
                    Text(
                        text = state.statusDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // ── Error card ───────────────────────────────────────────
            state.errorMessage?.let { error ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Error, null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(8.dp))
                            Text("Error", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // ── Unknown sources permission prompt ────────────────────
            if (state.needsInstallPermission) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Permission Required",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            "Enable 'Allow from this source' for App Cloner in Android Settings, then tap Continue Install.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { context.startActivity(viewModel.getUnknownSourcesIntent()) }
                            ) { Text("Open Settings") }
                            Button(
                                onClick = { viewModel.retryInstallAfterPermission() }
                            ) { Text("Continue Install") }
                        }
                    }
                }
            }

            // ── Phase 4 Modification Report ──────────────────────────
            state.modificationReport?.let { report ->
                ModificationReportCard(report)
            }

            // ── Phase 5 Signing Verification ─────────────────────────
            state.signingVerification?.let { ver ->
                SigningVerificationCard(ver)
            }

            // ── Bottom actions ───────────────────────────────────────
            Spacer(Modifier.height(4.dp))
            if (state.isFinished) {
                Button(
                    onClick = onFinished,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("View Cloned Apps")
                }
            } else if (state.errorMessage != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.weight(1f)
                    ) { Text("Back") }
                    Button(
                        onClick = { viewModel.startPipeline() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Retry")
                    }
                }
            }
        }
    }
}

@Composable
private fun PipelineStep(label: String, state: StepState) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        when (state) {
            StepState.PENDING -> Icon(
                Icons.Default.HourglassEmpty,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            StepState.IN_PROGRESS -> CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.5.dp
            )
            StepState.DONE -> Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            StepState.FAILED -> Icon(
                Icons.Default.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ModificationReportCard(report: ApkModifier.ModificationReport) {
    Card(elevation = CardDefaults.cardElevation(1.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, null, modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Modification Report", style = MaterialTheme.typography.titleSmall)
            }
            HorizontalDivider()
            Text(
                "Rewritten providers: ${report.rewrittenAuthorities} · permissions: ${report.rewrittenPermissions}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Hardcoded DEX package refs: ${report.hardcodedDexPackageRefs}",
                style = MaterialTheme.typography.bodySmall
            )
            if (report.nativeAbisFound.isNotEmpty()) {
                Text(
                    "Native ABIs: ${report.nativeAbisFound.joinToString(", ")} " +
                        if (report.abiCompatible) "(Compatible)" else "(Mismatch)",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (report.warnings.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                report.warnings.forEach { warning ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            Icons.Default.Warning,
                            null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Text(warning, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SigningVerificationCard(ver: ApkSignerManager.SigningVerification) {
    Card(elevation = CardDefaults.cardElevation(1.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.VerifiedUser, null, modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Signing & Validation", style = MaterialTheme.typography.titleSmall)
            }
            HorizontalDivider()
            Text(
                "Schemes: v1=${ver.v1Verified} · v2=${ver.v2Verified} · v3=${ver.v3Verified}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Clone Cert SHA-256: ${ver.clonedCertSha256.take(29)}…",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            )
            ver.originalCertSha256?.let { orig ->
                Text(
                    "Original Cert SHA-256: ${orig.take(29)}…",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

