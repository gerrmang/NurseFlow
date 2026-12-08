package com.nurseflow.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nurseflow.app.R

/**
 * Same tokens as the web client after its redesign (#93, #103): emerald brand, light mint chrome, light only
 * (design decision 2), shift colours of web/src/redesign.css.
 */
object NurseFlowColors {
    val canvas = Color(0xFFF6F6F7)
    val surface = Color(0xFFFFFFFF)
    val subtle = Color(0xFFF1F1F3)
    val border = Color(0xFFE6E6E9)
    val borderStrong = Color(0xFFD4D4D8)
    val text = Color(0xFF18181B)
    val secondary = Color(0xFF5F5F6A)
    val muted = Color(0xFF7A7A84)
    val brand = Color(0xFF0A7F6B)
    val brandBright = Color(0xFF14A38A)
    val brandDeep = Color(0xFF08665A)
    val brandSoft = Color(0xFFE3F3EF)
    val violet = Color(0xFF6FD3BD)
    val navy = Color(0xFF12312B)
    val navy2 = Color(0xFF1F3B35)
    /** Light mint surface for the login header (web sidebar and login hero). */
    val mint = Color(0xFFEEF7F4)
    val mintBorder = Color(0xFFD6EBE4)
    val danger = Color(0xFFD1343A)
    val dangerSoft = Color(0xFFFDECEC)
    val warning = Color(0xFF8F5800)
    val warningSoft = Color(0xFFFFF4DB)
    val success = Color(0xFF16794A)
    val successSoft = Color(0xFFE3F6EC)
    val info = Color(0xFF2456B8)
    val infoSoft = Color(0xFFE7EEFB)
    val dayBg = Color(0xFFFFF3D6)
    val dayFg = Color(0xFF9A5B00)
    val eveningBg = Color(0xFFDFF1FF)
    val eveningFg = Color(0xFF0B6BB3)
    val nightBg = Color(0xFFECE8FF)
    val nightFg = Color(0xFF5B34D6)
    val offBg = Color(0xFFEEF0F5)
    val offFg = Color(0xFF6B7290)
    val sofBg = Color(0xFFF3EFFC)
    val sofFg = Color(0xFF5B3FA8)
    val leaveBg = Color(0xFFF7E6EE)
    val leaveFg = Color(0xFF93285F)
    /** One flat brand fill for coloured headers; no gradients (they read as template decoration). */
    val heroBrush: Brush get() = SolidColor(brand)
}

/** Noto Sans KR (variable font) for every text, as on the web (design decision 1). */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val NotoSansKr = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
    Font(R.font.noto_sans_kr, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
})

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = NotoSansKr, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

/**
 * Figma A안 sizes (2026-12-01): 화면 제목 18/26, 섹션 제목 15/22, 본문 13/19, 본문 강조 14/20, 라벨·캡션 12/16,
 * 버튼 15/20, 디스플레이 24/32.
 */
val NurseFlowTypography = Typography(
    displaySmall = style(24, 32, FontWeight.Bold),
    headlineLarge = style(24, 32, FontWeight.Bold),
    headlineMedium = style(20, 28, FontWeight.Bold),
    headlineSmall = style(18, 26, FontWeight.Bold),
    titleLarge = style(18, 26, FontWeight.Bold),
    titleMedium = style(15, 22, FontWeight.Bold),
    titleSmall = style(14, 20, FontWeight.Bold),
    bodyLarge = style(14, 20, FontWeight.Medium),
    bodyMedium = style(13, 19),
    bodySmall = style(12, 16),
    labelLarge = style(15, 20, FontWeight.Bold),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(12, 16),
)

@Composable
fun NurseFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = NurseFlowColors.brand,
            onPrimary = Color.White,
            primaryContainer = NurseFlowColors.brandSoft,
            onPrimaryContainer = NurseFlowColors.brandDeep,
            secondary = NurseFlowColors.brandDeep,
            secondaryContainer = NurseFlowColors.brandSoft,
            onSecondaryContainer = NurseFlowColors.brandDeep,
            background = NurseFlowColors.canvas,
            onBackground = NurseFlowColors.text,
            surface = NurseFlowColors.surface,
            onSurface = NurseFlowColors.text,
            surfaceVariant = NurseFlowColors.subtle,
            onSurfaceVariant = NurseFlowColors.secondary,
            surfaceContainerLowest = NurseFlowColors.surface,
            surfaceContainerLow = NurseFlowColors.surface,
            surfaceContainer = NurseFlowColors.surface,
            surfaceContainerHigh = NurseFlowColors.surface,
            surfaceContainerHighest = NurseFlowColors.subtle,
            outline = NurseFlowColors.borderStrong,
            outlineVariant = NurseFlowColors.border,
            error = NurseFlowColors.danger,
            errorContainer = NurseFlowColors.dangerSoft,
        ),
        typography = NurseFlowTypography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp),
            large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(20.dp),
        ),
        content = content,
    )
}
