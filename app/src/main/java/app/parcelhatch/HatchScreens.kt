package app.parcelhatch

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HomeScreen(
    palette: HatchPalette,
    decision: BackendDecision,
    statusDetail: String,
    busy: Boolean,
    onPair: (BackendKind) -> Unit,
    onOpenBackend: (BackendKind) -> Unit,
    onGetBackend: (BackendKind) -> Unit,
    onRefresh: () -> Unit,
    onChooseApk: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            "ParcelHatch",
            color = palette.ink,
            fontSize = 36.sp,
            letterSpacing = (-0.5).sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "Install APKs through the shell route, paired with Shevery " +
                "(or Shizuku). " +
                "Tap an APK in Files, or choose one here.",
            color = palette.muted,
            fontSize = 16.sp,
            lineHeight = 22.sp,
        )
        StatusPlate(palette, decision.status, statusDetail)
        BackendActions(palette, decision, onPair, onOpenBackend, onGetBackend)
        HatchButton(
            palette,
            if (busy) "Reading package…" else "Choose APK",
            primary = true,
            enabled = !busy,
            onClick = onChooseApk,
        )
        HatchButton(palette, "Refresh status", primary = false, onClick = onRefresh)
        HatchSteelPlate(palette, Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Make ParcelHatch the default",
                    color = palette.ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Open any APK in Files, choose ParcelHatch, then Always. " +
                        "Android keeps that choice; ParcelHatch cannot set or " +
                        "detect it for you.",
                    color = palette.muted,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                )
            }
        }
        Text(
            "Version ${BuildConfig.VERSION_NAME} · No internet permission",
            color = palette.muted,
            fontSize = 13.sp,
        )
    }
}

@Composable
fun SheetScreen(
    palette: HatchPalette,
    phase: SheetPhase,
    candidate: CandidateInfo?,
    fileName: String,
    decision: BackendDecision,
    statusDetail: String,
    writtenBytes: Long,
    totalBytes: Long,
    failureText: String,
    rawOutput: String,
    canOpenApp: Boolean,
    onPair: (BackendKind) -> Unit,
    onOpenBackend: (BackendKind) -> Unit,
    onGetBackend: (BackendKind) -> Unit,
    onInstall: () -> Unit,
    onOpenApp: () -> Unit,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Install parcel",
                color = palette.ink,
                fontSize = 29.sp,
                letterSpacing = (-0.4).sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (phase == SheetPhase.SUCCESS) {
                StampChip(palette, "INSTALLED", palette.success)
            }
        }

        when (phase) {
            SheetPhase.READING -> HatchPlate(palette, Modifier.fillMaxWidth()) {
                Text(
                    "Reading package…",
                    color = palette.cardInk,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            SheetPhase.INVALID -> HatchPlate(palette, Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("⚠", color = palette.warningOnCard, fontSize = 18.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "This file isn't a readable APK",
                            color = palette.cardInk,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        if (fileName.isNotEmpty()) {
                            "$fileName could not be read as an Android package. " +
                                "Nothing was installed."
                        } else {
                            "The file could not be read as an Android package. " +
                                "Nothing was installed."
                        },
                        color = palette.cardMuted,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                    )
                }
            }
            else -> if (candidate != null) {
                ParcelCard(palette, candidate)
            }
        }

        StatusPlate(palette, decision.status, statusDetail)
        if (phase != SheetPhase.SUCCESS && phase != SheetPhase.INSTALLING) {
            BackendActions(palette, decision, onPair, onOpenBackend, onGetBackend)
        }

        if (phase == SheetPhase.INSTALLING) {
            ProgressSeam(palette, writtenBytes, totalBytes)
        }

        if (phase == SheetPhase.FAILURE && failureText.isNotEmpty()) {
            HatchPlate(palette, Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        failureText,
                        color = palette.failureOnCard,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 22.sp,
                    )
                    if (rawOutput.isNotEmpty()) {
                        DetailsDisclosure(palette, "Details", rawOutput)
                    }
                }
            }
        }

        when (phase) {
            SheetPhase.READY, SheetPhase.FAILURE -> {
                HatchButton(
                    palette,
                    if (phase == SheetPhase.FAILURE) "Try again" else "Install",
                    primary = true,
                    enabled = decision.isReady && candidate != null,
                    onClick = onInstall,
                )
                HatchButton(palette, "Done", primary = false, onClick = onDone)
            }
            SheetPhase.INSTALLING -> HatchButton(
                palette, "Installing…", primary = true, enabled = false, onClick = {},
            )
            SheetPhase.SUCCESS -> {
                if (canOpenApp) {
                    HatchButton(palette, "Open app", primary = true, onClick = onOpenApp)
                }
                HatchButton(palette, "Done", primary = false, onClick = onDone)
            }
            SheetPhase.INVALID -> HatchButton(
                palette, "Done", primary = true, onClick = onDone,
            )
            SheetPhase.READING -> HatchButton(
                palette, "Done", primary = false, onClick = onDone,
            )
        }
    }
}

@Composable
private fun ParcelCard(palette: HatchPalette, candidate: CandidateInfo) {
    HatchPlate(palette, Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Recessed icon medallion: inset well, inner seam, the
                // icon seated in it rather than pasted on the card.
                Box(
                    Modifier
                        .size(76.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(
                                    androidx.compose.ui.graphics.Color(0xFFDDE2E9),
                                    androidx.compose.ui.graphics.Color(0xFFF2F4F7),
                                )
                            )
                        )
                        .border(
                            1.dp,
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(
                                    androidx.compose.ui.graphics.Color(0xFFB9C1CD),
                                    androidx.compose.ui.graphics.Color.White,
                                )
                            ),
                            RoundedCornerShape(19.dp),
                        )
                        .semantics { contentDescription = "${candidate.label} icon" },
                    contentAlignment = Alignment.Center,
                ) {
                    // Inner seam ring.
                    Box(
                        Modifier
                            .size(66.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .border(
                                1.dp,
                                androidx.compose.ui.graphics.Color(0xFFC9D0DA),
                                RoundedCornerShape(15.dp),
                            )
                    )
                    val icon = candidate.icon
                    if (icon != null) {
                        Image(
                            bitmap = icon.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                        )
                    } else {
                        Text("APK", color = palette.accentOnCard, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        candidate.label,
                        color = palette.cardInk,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 25.sp,
                    )
                    Text(
                        candidate.packageName,
                        color = palette.cardMuted,
                        fontSize = 13.sp,
                    )
                    Text(
                        "Version ${candidate.versionName} · ${formatBytes(candidate.sizeBytes)}",
                        color = palette.cardMuted,
                        fontSize = 14.sp,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StampChip(
                    palette,
                    InstalledComparison.stampText(candidate.installedStatus),
                    when (candidate.installedStatus) {
                        InstalledStatus.UPDATE -> palette.accentOnCard
                        InstalledStatus.SAME_VERSION -> palette.cardMuted
                        InstalledStatus.OLDER_THAN_INSTALLED -> palette.warningOnCard
                        InstalledStatus.UNKNOWN -> palette.cardMuted
                    },
                )
                Text(
                    when (candidate.installedStatus) {
                        InstalledStatus.UPDATE ->
                            "Installed ${candidate.installedVersionName ?: ""} → ${candidate.versionName}"
                        InstalledStatus.SAME_VERSION ->
                            "Same version as installed — reinstall"
                        InstalledStatus.OLDER_THAN_INSTALLED ->
                            "Older than installed ${candidate.installedVersionName ?: ""}"
                        InstalledStatus.UNKNOWN -> "Installed status unknown"
                    },
                    color = palette.cardMuted,
                    fontSize = 14.sp,
                )
            }
            PackageDetails(palette, candidate)
        }
    }
}

@Composable
private fun DetailsDisclosure(palette: HatchPalette, title: String, body: String) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (expanded) "$title ▾" else "$title ▸",
            color = palette.accentOnCard,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp)
                .semantics { contentDescription = "$title, tap to ${if (expanded) "hide" else "show"}" },
        )
        if (expanded) {
            SelectionContainer {
                Text(
                    body,
                    color = palette.cardMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

/** Package details as proper rows with separators (0.2.1 refinement). */
@Composable
private fun PackageDetails(palette: HatchPalette, candidate: CandidateInfo) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(
            if (expanded) "Package details ▾" else "Package details ▸",
            color = palette.accentOnCard,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(vertical = 6.dp)
                .semantics {
                    contentDescription =
                        "Package details, tap to ${if (expanded) "hide" else "show"}"
                },
        )
        if (expanded) {
            val rows = listOf(
                "File" to candidate.fileName,
                "Package" to candidate.packageName,
                "Version" to "${candidate.versionName} (${candidate.versionCode})",
                "Size" to "${formatBytes(candidate.sizeBytes)} · ${candidate.sizeBytes} bytes",
            )
            rows.forEachIndexed { index, (label, value) ->
                if (index > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(
                                androidx.compose.ui.graphics.Color(0xFFE1E6ED)
                            )
                    )
                }
                DetailRow(palette, label, value)
            }
        }
    }
}

/**
 * State actions under the status plate (Gate 2): Pair and/or Open for the
 * backend selection picked, or Get Shevery (primary) / Get Shizuku
 * (secondary) when neither is present. The user never chooses a backend;
 * these buttons only follow the automatic selection.
 */
@Composable
private fun BackendActions(
    palette: HatchPalette,
    decision: BackendDecision,
    onPair: (BackendKind) -> Unit,
    onOpenBackend: (BackendKind) -> Unit,
    onGetBackend: (BackendKind) -> Unit,
) {
    decision.pairTarget?.let { target ->
        HatchButton(
            palette,
            "Pair with ${target.displayName}",
            primary = true,
            onClick = { onPair(target) },
        )
    }
    decision.openTarget?.let { target ->
        HatchButton(
            palette,
            "Open ${target.displayName}",
            primary = false,
            onClick = { onOpenBackend(target) },
        )
    }
    if (decision.showGetActions) {
        HatchButton(
            palette,
            "Get Shevery (recommended)",
            primary = true,
            onClick = { onGetBackend(BackendKind.SHEVERY) },
        )
        HatchButton(
            palette,
            "Get Shizuku",
            primary = false,
            onClick = { onGetBackend(BackendKind.SHIZUKU) },
        )
    }
}
