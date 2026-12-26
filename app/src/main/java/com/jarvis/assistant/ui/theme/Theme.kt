package com.jarvis.assistant.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val JarvisDarkScheme = darkColorScheme(
    primary = JarvisColors.White,
    onPrimary = JarvisColors.Black,
    secondary = JarvisColors.Gray,
    onSecondary = JarvisColors.Black,
    background = JarvisColors.Black,
    onBackground = JarvisColors.White,
    surface = JarvisColors.Black,
    onSurface = JarvisColors.White,
    surfaceVariant = JarvisColors.Black,
    onSurfaceVariant = JarvisColors.Gray,
    outline = JarvisColors.DividerDark,
    outlineVariant = JarvisColors.DividerDark
)

private val JarvisLightScheme = lightColorScheme(
    primary = JarvisColors.Black,
    onPrimary = JarvisColors.White,
    secondary = JarvisColors.Gray,
    onSecondary = JarvisColors.White,
    background = JarvisColors.White,
    onBackground = JarvisColors.Black,
    surface = JarvisColors.White,
    onSurface = JarvisColors.Black,
    surfaceVariant = JarvisColors.White,
    onSurfaceVariant = JarvisColors.Gray,
    outline = JarvisColors.DividerLight,
    outlineVariant = JarvisColors.DividerLight
)

@Composable
fun JarvisTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) JarvisDarkScheme else JarvisLightScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = JarvisTypography,
        content = content
    )
}
