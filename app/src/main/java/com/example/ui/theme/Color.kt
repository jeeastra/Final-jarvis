package com.example.ui.theme

import androidx.compose.ui.graphics.Color

val JarvisBg = Color(0xFF05060A)
val JarvisCard = Color(0xFF0E1018)
val JarvisAccent = Color(0xFFFF8C1A)
val JarvisDim = Color(0xFFA06A2C)
val JarvisText = Color(0xFFF4EDE4)
val JarvisSubtle = Color(0xFF8C7E6D)
val JarvisGreen = Color(0xFF39D98A)
val JarvisRed = Color(0xFFFF5A5F)

fun parseHexColor(hex: String, fallback: Color): Color {
    return try {
        val clean = hex.trim().removePrefix("#")
        if (clean.length == 6) {
            Color(android.graphics.Color.parseColor("#$clean"))
        } else fallback
    } catch (_: Exception) {
        fallback
    }
}
