package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

fun jarvisTypography(baseSizeSp: Int = 14): Typography {
    val base = baseSizeSp.coerceIn(11, 22)
    return Typography(
        titleLarge = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = (base + 6).sp,
            letterSpacing = 2.sp
        ),
        titleMedium = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = (base + 2).sp,
            letterSpacing = 1.sp
        ),
        bodyLarge = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            fontSize = base.sp,
            lineHeight = (base + 6).sp
        ),
        bodyMedium = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            fontSize = (base - 1).coerceAtLeast(11).sp,
            lineHeight = (base + 4).sp
        ),
        labelLarge = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = base.sp,
            letterSpacing = 1.2.sp
        ),
        labelSmall = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontSize = (base - 3).coerceAtLeast(10).sp,
            letterSpacing = 0.6.sp
        )
    )
}
