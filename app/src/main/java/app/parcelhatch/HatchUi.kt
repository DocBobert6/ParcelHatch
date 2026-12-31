package app.parcelhatch

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

/**
 * Hatch Steel Depthform kit — single dark-gunmetal theme (Robert,
 * 2026-12-30; spec §8.1). One theme only: brushed gunmetal ground, light
 * parcel card and inset steel plates raised off it with layered shadows
 * and beveled edges, signal blue doing all active-state work. Green only
 * paired/success, red only failure/missing, amber only a small warning
 * mark. No cream, no retro, not minimalist, not maximalist — material
 * layers with one light source from top-left.
 *
 * Measured contrast: ink on gunmetal 14.11:1, muted on gunmetal 8.56:1,
 * ink on steel 9.45:1, card ink on card 17.05:1, card muted 6.49:1,
 * white on lever blue 5.17:1.
 */
data class HatchPalette(
    val background: Color,      // gunmetal ground
    val groundTop: Color,
    val groundBottom: Color,
    val surface: Color,         // light parcel card
    val raised: Color,          // steel plate
    val steelTop: Color,
    val steelBottom: Color,
    val border: Color,
    val ink: Color,             // on gunmetal / steel
    val muted: Color,           // on gunmetal / steel
    val cardInk: Color,         // on light card
    val cardMuted: Color,       // on light card
    val accent: Color,
    val onAccent: Color,
    val accentText: Color,      // blue text on gunmetal
    val accentOnCard: Color,    // blue text on light card
    val success: Color,         // lamp on steel
    val successOnCard: Color,
    val failure: Color,         // lamp on steel
    val failureOnCard: Color,
    val warning: Color,
    val warningOnCard: Color,
)

val HatchGunmetal = HatchPalette(
    background = Color(0xFF20252D),
    groundTop = Color(0xFF2B313A),
    groundBottom = Color(0xFF14181F),
    surface = Color(0xFFFAFAFA),
    raised = Color(0xFF39414D),
    steelTop = Color(0xFF454F5D),
    steelBottom = Color(0xFF272E38),
    border = Color(0xFF4B5462),
    ink = Color(0xFFF4F5F7),
    muted = Color(0xFFB9C2CE),
    cardInk = Color(0xFF14181F),
    cardMuted = Color(0xFF525C6B),
    accent = Color(0xFF2563EB),
    onAccent = Color(0xFFFFFFFF),
    accentText = Color(0xFF7AA7F0),
    accentOnCard = Color(0xFF2563EB),
    success = Color(0xFF4ADE80),
    successOnCard = Color(0xFF15803D),
    failure = Color(0xFFF87171),
    failureOnCard = Color(0xFFDC2626),
    warning = Color(0xFFFBBF24),
    warningOnCard = Color(0xFFB45309),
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

/**
 * Brushed gunmetal ground: vertical gradient, fine deterministic brush
 * hairlines, soft vignette. Cards sit ON this, not in flat gray.
 */
@Composable
fun GunmetalGround(palette: HatchPalette, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(palette.groundTop, palette.background, palette.groundBottom)
                )
            )
            .drawBehind {
                // Brushed-metal hairlines: deterministic, subtle.
                var x = 0f
                var i = 0
                while (x < size.width) {
                    val a = 0.018f + 0.02f * (0.5f + 0.5f * sin(i * 12.9898f))
                    drawLine(
                        color = if (i % 2 == 0) Color.White.copy(alpha = a)
                        else Color.Black.copy(alpha = a + 0.012f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1f,
                    )
                    x += 3f
                    i++
                }
                // Soft vignette, light pooled top-left.
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.34f)),
                        center = Offset(size.width * 0.32f, size.height * 0.18f),
                        radius = size.maxDimension * 0.95f,
                    )
                )
            },
    ) { content() }
}

/** Bevel edge: light catches the top, shade under the bottom. */
private fun bevelBrush(top: Color, bottom: Color): Brush =
    Brush.verticalGradient(listOf(top, bottom))

/**
 * Light parcel card raised off the gunmetal: layered shadow, beveled
 * top edge, steel seam. Content text uses cardInk/cardMuted.
 */
@Composable
fun HatchPlate(
    palette: HatchPalette,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .shadow(14.dp, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .shadow(4.dp, shape, clip = false)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFFFFFFFF), palette.surface, Color(0xFFECEEF1))
                )
            )
            .border(
                1.dp,
                bevelBrush(Color.White.copy(alpha = 0.9f), Color(0xFFC6CCD6)),
                shape,
            )
            .padding(18.dp),
    ) { content() }
}

/**
 * Inset steel plate: darker than the ground's light pool, inner top
 * shade line and bottom edge highlight so it reads machined, not flat.
 */
@Composable
fun HatchSteelPlate(
    palette: HatchPalette,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .shadow(10.dp, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.steelTop, palette.steelBottom)))
            .border(
                1.dp,
                bevelBrush(Color.White.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.55f)),
                shape,
            ),
    ) {
        // Inner shade under the top edge (inset feel).
        Box(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent)
                    )
                )
        )
        Box(Modifier.padding(18.dp)) { content() }
    }
}

/**
 * The lever: signal-blue gradient, top edge highlight, sinks when
 * pressed. Secondary is a raised steel plate, never flat white.
 */
@Composable
fun HatchButton(
    palette: HatchPalette,
    text: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(15.dp)
    val brush = when {
        !enabled -> Brush.verticalGradient(listOf(Color(0xFF3A424E), Color(0xFF2A303A)))
        primary -> Brush.verticalGradient(
            listOf(Color(0xFF3B82F6), palette.accent, Color(0xFF1D4ED8))
        )
        else -> Brush.verticalGradient(listOf(palette.steelTop, palette.steelBottom))
    }
    val content = when {
        !enabled -> palette.muted
        primary -> palette.onAccent
        else -> palette.ink
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .offset(y = if (pressed && enabled) 2.dp else 0.dp)
            .shadow(
                if (pressed || !enabled) 3.dp else 9.dp, shape, clip = false,
                ambientColor = Color.Black, spotColor = Color.Black,
            )
            .clip(shape)
            .background(brush)
            .border(
                1.dp,
                bevelBrush(
                    Color.White.copy(alpha = if (primary) 0.55f else 0.32f),
                    Color.Black.copy(alpha = 0.45f),
                ),
                shape,
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        // Top edge highlight strip.
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.5.dp)
                .align(Alignment.TopCenter)
                .background(Color.White.copy(alpha = if (enabled) 0.35f else 0.10f))
        )
        Text(text, color = content, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

fun lampColor(palette: HatchPalette, status: BackendStatus): Color = when (status) {
    BackendStatus.READY -> palette.success
    BackendStatus.NOT_GRANTED, BackendStatus.CHECKING -> palette.accentText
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

/** Dock lamp in a machined bezel on the steel plate; always with words. */
@Composable
fun StatusPlate(palette: HatchPalette, status: BackendStatus, detail: String) {
    val lamp = lampColor(palette, status)
    HatchSteelPlate(palette, Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Bezel ring with the lamp glowing inside it.
                Box(
                    Modifier
                        .size(24.dp)
                        .shadow(3.dp, CircleShape, clip = false)
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF59636F), Color(0xFF232933))
                            )
                        )
                        .border(
                            1.dp,
                            bevelBrush(
                                Color.White.copy(alpha = 0.4f),
                                Color.Black.copy(alpha = 0.6f),
                            ),
                            CircleShape,
                        )
                        .semantics { contentDescription = "Status lamp: ${statusTitle(status)}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(13.dp)
                            .shadow(
                                6.dp, CircleShape, clip = false,
                                ambientColor = lamp, spotColor = lamp,
                            )
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(Color.White.copy(alpha = 0.85f), lamp, lamp)
                                )
                            )
                    )
                }
                Spacer(Modifier.width(11.dp))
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

/**
 * Stamped tag: outlined ink stamp, slight rotation, faint ink wash —
 * honest, not cute (spec §8.2).
 */
@Composable
fun StampChip(palette: HatchPalette, text: String, color: Color) {
    Box(
        modifier = Modifier
            .rotate(-1.2f)
            .shadow(2.dp, RoundedCornerShape(6.dp), clip = false)
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.07f))
            .border(1.5.dp, color.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp)
            .semantics { contentDescription = "Status stamp: $text" },
    ) {
        Text(
            text,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
        )
    }
}

/** Progress seam: inset track in the gunmetal, glowing fill, real bytes. */
@Composable
fun ProgressSeam(palette: HatchPalette, written: Long, total: Long) {
    val fraction = if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Color(0xFF11151B))
                .border(
                    1.dp,
                    bevelBrush(Color.Black.copy(alpha = 0.7f), Color.White.copy(alpha = 0.18f)),
                    RoundedCornerShape(5.dp),
                )
                .semantics {
                    contentDescription =
                        "Install progress ${formatBytes(written)} of ${formatBytes(total)}"
                },
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(10.dp)
                    .shadow(
                        5.dp, RoundedCornerShape(5.dp), clip = false,
                        ambientColor = palette.accent, spotColor = palette.accent,
                    )
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF1D4ED8), palette.accent, Color(0xFF60A5FA))
                        )
                    ),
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

/** Detail row on the light card: letter-spaced label, tabular value. */
@Composable
fun DetailRow(palette: HatchPalette, label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label.uppercase(),
            color = palette.cardMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.1.sp,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            value,
            color = palette.cardInk,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}
