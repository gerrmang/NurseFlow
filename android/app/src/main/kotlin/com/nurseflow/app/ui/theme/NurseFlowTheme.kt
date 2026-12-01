package com.nurseflow.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nurseflow.app.R

object NurseFlowColors {
    val canvas = Color(0xFFF4F6F8)
    val surface = Color(0xFFFFFFFF)
    val subtle = Color(0xFFEEF2F5)
    val border = Color(0xFFE3E8EE)
    val borderStrong = Color(0xFFC5CED8)
    val text = Color(0xFF18212B)
    val secondary = Color(0xFF5B6775)
    val muted = Color(0xFF5F6B7A)
    val brand = Color(0xFF0F8B7E)
    val brandStrong = Color(0xFF0E7C71)
    val brandDeep = Color(0xFF0B5F57)
    val brandSoft = Color(0xFFE0F3F0)
    val danger = Color(0xFFC62828)
    val dangerSoft = Color(0xFFFDECEC)
    val warning = Color(0xFF8F5800)
    val warningSoft = Color(0xFFFFF4DB)
    val info = Color(0xFF2456B8)
    val infoSoft = Color(0xFFE7EEFB)
    val success = Color(0xFF0B6B4F)
    val successSoft = Color(0xFFE8F7F2)
    val sofBg = Color(0xFFF1EDFA)
    val sofFg = Color(0xFF4A3A8C)
    val dayBg = Color(0xFFFFF1CC)
    val dayFg = Color(0xFF8A5100)
    val eveningBg = Color(0xFFDCEBFF)
    val eveningFg = Color(0xFF1F5FD1)
    val nightBg = Color(0xFFE9E3FF)
    val nightFg = Color(0xFF5B3CC4)
    val offBg = Color(0xFFEEF1F4)
    val offFg = Color(0xFF5B6775)
    val leaveBg = Color(0xFFF7E6EE)
    val leaveFg = Color(0xFF93285F)
}

// This variable font defaults to wght=100. Select each weight explicitly;
// a default Font entry otherwise renders normal body copy at the thin axis.
@OptIn(ExperimentalTextApi::class)
private val nurseFlowFont = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { weight ->
        Font(R.font.noto_sans_kr, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
    }
)
private fun text(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = nurseFlowFont, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight,
)
private val nurseFlowTypography = Typography(
    headlineSmall = text(24, 32, FontWeight.Bold),
    titleLarge = text(20, 28, FontWeight.Bold),
    titleMedium = text(16, 24, FontWeight.Bold),
    titleSmall = text(14, 20, FontWeight.Bold),
    bodyLarge = text(14, 20), bodyMedium = text(14, 20), bodySmall = text(11, 14, FontWeight.Medium),
    labelLarge = text(15, 22, FontWeight.Bold), labelMedium = text(12, 16, FontWeight.Bold), labelSmall = text(11, 14, FontWeight.Medium),
)

@Composable
fun NurseFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = NurseFlowColors.brandStrong,
            onPrimary = Color.White,
            background = NurseFlowColors.canvas,
            surface = NurseFlowColors.surface,
            onSurface = NurseFlowColors.text,
            onSurfaceVariant = NurseFlowColors.secondary,
            surfaceVariant = NurseFlowColors.subtle,
            surfaceContainer = NurseFlowColors.surface,
            surfaceContainerHigh = NurseFlowColors.surface,
            surfaceContainerHighest = NurseFlowColors.surface,
            surfaceContainerLow = NurseFlowColors.surface,
            surfaceContainerLowest = NurseFlowColors.surface,
            surfaceBright = NurseFlowColors.surface,
            surfaceDim = NurseFlowColors.canvas,
            outline = NurseFlowColors.borderStrong,
            outlineVariant = NurseFlowColors.border,
            error = NurseFlowColors.danger,
            errorContainer = NurseFlowColors.dangerSoft,
            secondaryContainer = NurseFlowColors.brandSoft,
            onSecondaryContainer = NurseFlowColors.brandDeep,
        ),
        typography = nurseFlowTypography,
        shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(16.dp)),
        content = content
    )
}
