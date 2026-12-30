package app.parcelhatch

import android.graphics.Bitmap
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Hatch Steel Depthform kit (spec §8.1, palette chosen 2026-12-30
 * 2026-12-30). Layered opaque surfaces, hairline steel seams, one accent
 * (signal blue) doing all active-state work; green only for paired/
 * success, red only for failure/missing, amber only as a small warning
 * mark. No cream, no retro orange/green anywhere.
 */
data class HatchPalette(
    val background: Color,
    val surface: Color,
    val raised: Color,
    val border: Color,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val accentText: Color,
    val success: Color,
    val failure: Color,
    val warning: Color,
    val dark: Boolean,
)

val HatchLight = HatchPalette(
    background = Color(0xFFF4F5F7),
    surface = Color(0xFFFAFAFA),
    raised = Color(0xFFFFFFFF),
    border = Color(0xFFD9DEE6),
    ink = Color(0xFF14181F),
    muted = Color(0xFF5B6472),
    accent = Color(0xFF2563EB),
    onAccent = Color(0xFFFFFFFF),
    accentText = Color(0xFF2563EB),
    success = Color(0xFF15803D),
    failure = Color(0xFFDC2626),
    warning = Color(0xFFB45309),
    dark = false,
)

val HatchDark = HatchPalette(
    background = Color(0xFF14181F),
    surface = Color(0xFF1C2129),
    raised = Color(0xFF242B36),
    border = Color(0xFF323B48),
    ink = Color(0xFFF4F5F7),
    muted = Color(0xFFA7B0BE),
    accent = Color(0xFF2563EB),
    onAccent = Color(0xFFFFFFFF),
    accentText = Color(0xFF7AA7F0),
    success = Color(0xFF4ADE80),
    failure = Color(0xFFF87171),
    warning = Color(0xFFFBBF24),
    dark = true,
)

/** OLED dark variant tokens (spec §8.1); toggle arrives with settings. */
val HatchOled = HatchDark.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF0A0C0F),
    raised = Color(0xFF12161C),
    border = Color(0xFF262D38),
)

enum class BackendStatus {
    CHECKING, NOT_INSTALLED, NOT_RUNNING, NOT_GRANTED, READY, TOO_OLD, ERROR
}

enum class SheetPhase { READING, READY, INSTALLING, SUCCESS, FAILURE, INVALID }

data class CandidateInfo(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val sizeBytes: Long,
    val fileName: String,
    val icon: Bitmap?,
    val installedStatus: InstalledStatus,
    val installedVersionName: String?,
)

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

/** Raised plate: opaque surface, steel seam, soft shadow (one light). */
@Composable
fun HatchPlate(
    palette: HatchPalette,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .shadow(3.dp, RoundedCornerShape(16.dp), clip = false)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface)
            .border(1.dp, palette.border, RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) { content() }
}

/** The lever: signal-blue primary action; outlined steel secondary. */
@Composable
fun HatchButton(
    palette: HatchPalette,
    text: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val container = when {
        !enabled -> palette.border
        primary -> palette.accent
        else -> palette.raised
    }
    val content = when {
        !enabled -> palette.muted
        primary -> palette.onAccent
        else -> palette.ink
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .shadow(if (primary && enabled) 4.dp else 1.dp, RoundedCornerShape(14.dp), clip = false)
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .border(1.dp, if (primary) container else palette.border, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = content, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

fun lampColor(palette: HatchPalette, status: BackendStatus): Color = when (status) {
    BackendStatus.READY -> palette.success
    BackendStatus.NOT_GRANTED, BackendStatus.CHECKING -> palette.accent
    BackendStatus.NOT_INSTALLED, BackendStatus.NOT_RUNNING,
    BackendStatus.TOO_OLD, BackendStatus.ERROR -> palette.failure
}

fun statusTitle(status: BackendStatus): String = when (status) {
    BackendStatus.CHECKING -> "Checking Shevery…"
    BackendStatus.NOT_INSTALLED -> "Shevery not installed"
    BackendStatus.NOT_RUNNING -> "Shevery not running"
    BackendStatus.NOT_GRANTED -> "Not paired yet"
    BackendStatus.READY -> "Paired with Shevery"
    BackendStatus.TOO_OLD -> "Shevery needs updating"
    BackendStatus.ERROR -> "Shevery error"
}

/** Dock lamp on a raised plate; always with words, never colour alone. */
@Composable
fun StatusPlate(palette: HatchPalette, status: BackendStatus, detail: String) {
    HatchPlate(palette, Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(14.dp)
                        .shadow(2.dp, CircleShape, clip = false)
                        .clip(CircleShape)
                        .background(lampColor(palette, status))
                        .border(1.dp, palette.border, CircleShape)
                        .semantics { contentDescription = "Status lamp: ${statusTitle(status)}" },
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    statusTitle(status),
                    color = palette.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (detail.isNotEmpty()) {
                Text(detail, color = palette.muted, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }
    }
}

/** Stamped mark, rotated a degree — honest, not cute (spec §8.2). */
@Composable
fun StampChip(palette: HatchPalette, text: String, color: Color) {
    Box(
        modifier = Modifier
            .rotate(-1f)
            .clip(RoundedCornerShape(6.dp))
            .border(1.5.dp, color, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .semantics { contentDescription = "Status stamp: $text" },
    ) {
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

/** Progress seam: fills with real streamed bytes. */
@Composable
fun ProgressSeam(palette: HatchPalette, written: Long, total: Long) {
    val fraction = if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(palette.border)
                .semantics {
                    contentDescription =
                        "Install progress ${formatBytes(written)} of ${formatBytes(total)}"
                },
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.accent),
            )
        }
        Text(
            if (written >= total && total > 0) {
                "Installing…"
            } else {
                "${formatBytes(written)} of ${formatBytes(total)} through the hatch"
            },
            color = palette.muted,
            fontSize = 14.sp,
        )
    }
}

@Composable
fun DetailRow(palette: HatchPalette, label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = palette.muted, fontSize = 14.sp)
        Spacer(Modifier.width(16.dp))
        Text(
            value,
            color = palette.ink,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}
