package com.restpro.caller.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * ملف الهوية البصرية المركزي.
 * عند توفر شعار وألوان RestPro الرسمية، عدّل القيم هنا وملف res/drawable/ic_restpro_logo.xml
 * وres/values/colors.xml فقط دون إعادة برمجة شاشات التطبيق.
 */
object BrandConfig {
    const val APP_TITLE = "RestPro"
    const val CONNECTED_HEADLINE = "متصل بنظام RestPro"

    val Primary = Color(0xFF0F766E)
    val PrimaryDark = Color(0xFF115E59)
    val Background = Color(0xFFF6F8FA)
    val Surface = Color(0xFFFFFFFF)
    val OnSurface = Color(0xFF0F172A)
    val OnSurfaceMuted = Color(0xFF475569)
    val Border = Color(0xFFE2E8F0)
    val Success = Color(0xFF15803D)
    val Warning = Color(0xFFB45309)
    val Error = Color(0xFFB91C1C)
}
