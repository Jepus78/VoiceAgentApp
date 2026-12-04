package com.personal.voiceagent.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AppColors {
    val Primary = Color(0xFF9B2F00)
    val OnPrimary = Color(0xFFFFFFFF)
    val PrimaryContainer = Color(0xFFC2410C)
    val OnPrimaryContainer = Color(0xFFFFECE7)

    val Secondary = Color(0xFF006A63)
    val OnSecondary = Color(0xFFFFFFFF)
    val SecondaryContainer = Color(0xFF99EFE5)
    val OnSecondaryContainer = Color(0xFF006F67)

    val Surface = Color(0xFFFBF9F6)
    val SurfaceContainerLowest = Color(0xFFFFFFFF)
    val SurfaceContainerLow = Color(0xFFF5F3F0)
    val SurfaceContainer = Color(0xFFEFEEEB)
    val SurfaceContainerHigh = Color(0xFFEAE8E5)
    val SurfaceContainerHighest = Color(0xFFE4E2DF)

    val OnSurface = Color(0xFF1B1C1A)
    val SurfaceVariant = Color(0xFFFFDBD0)
    val OnSurfaceVariant = Color(0xFF59413A)
    val Outline = Color(0xFF8D7168)
    val OutlineVariant = Color(0xFFE1BFB5)

    val InverseSurface = Color(0xFF30312F)
    val InverseOnSurface = Color(0xFFF2F0ED)
    val InversePrimary = Color(0xFFFFB59D)

    val Error = Color(0xFFBA1A1A)
    val ErrorContainer = Color(0xFFFFDAD6)
    val OnErrorContainer = Color(0xFF93000A)
}

private val EditorialLightColorScheme = lightColorScheme(
    primary = AppColors.Primary,
    onPrimary = AppColors.OnPrimary,
    primaryContainer = AppColors.PrimaryContainer,
    onPrimaryContainer = AppColors.OnPrimaryContainer,
    secondary = AppColors.Secondary,
    onSecondary = AppColors.OnSecondary,
    secondaryContainer = AppColors.SecondaryContainer,
    onSecondaryContainer = AppColors.OnSecondaryContainer,
    background = AppColors.Surface,
    onBackground = AppColors.OnSurface,
    surface = AppColors.Surface,
    onSurface = AppColors.OnSurface,
    surfaceVariant = AppColors.SurfaceVariant,
    onSurfaceVariant = AppColors.OnSurfaceVariant,
    outline = AppColors.Outline,
    outlineVariant = AppColors.OutlineVariant,
    inverseSurface = AppColors.InverseSurface,
    inverseOnSurface = AppColors.InverseOnSurface,
    inversePrimary = AppColors.InversePrimary,
    error = AppColors.Error,
    errorContainer = AppColors.ErrorContainer,
    onErrorContainer = AppColors.OnErrorContainer
)

@Composable
fun VoiceAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EditorialLightColorScheme,
        content = content
    )
}
