package com.restpro.caller.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val RestProColors = lightColorScheme(
    primary = BrandConfig.Primary,
    onPrimary = Color.White,
    secondary = BrandConfig.OnSurfaceMuted,
    background = BrandConfig.Background,
    surface = BrandConfig.Surface,
    onSurface = BrandConfig.OnSurface,
    onSurfaceVariant = BrandConfig.OnSurfaceMuted,
    error = BrandConfig.Error,
    outline = BrandConfig.Border
)

@Composable
fun RestProCallerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RestProColors,
        content = content
    )
}
