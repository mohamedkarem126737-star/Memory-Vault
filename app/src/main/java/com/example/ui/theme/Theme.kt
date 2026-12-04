package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = VaultGoldPrimaryDark,
    onPrimary = VaultOnGoldDark,
    primaryContainer = VaultGoldContainerDark,
    onPrimaryContainer = VaultOnGoldContainerDark,
    secondary = VaultIndigoSecondaryDark,
    onSecondary = VaultOnIndigoDark,
    secondaryContainer = VaultIndigoContainerDark,
    onSecondaryContainer = VaultOnIndigoContainerDark,
    tertiary = VaultMintTertiaryDark,
    onTertiary = VaultOnMintDark,
    tertiaryContainer = VaultMintContainerDark,
    onTertiaryContainer = VaultOnMintContainerDark,
    background = VaultBgDark,
    onBackground = VaultOnSurfaceDark,
    surface = VaultSurfaceDark,
    onSurface = VaultOnSurfaceDark,
    surfaceVariant = VaultSurfaceVariantDark,
    onSurfaceVariant = VaultOnSurfaceVariantDark,
    outline = VaultOutlineDark,
    error = VaultErrorDark,
    errorContainer = VaultErrorContainerDark,
)

private val LightColorScheme = lightColorScheme(
    primary = VaultGoldPrimaryLight,
    onPrimary = VaultOnGoldLight,
    primaryContainer = VaultGoldContainerLight,
    onPrimaryContainer = VaultOnGoldContainerLight,
    secondary = VaultIndigoSecondaryLight,
    onSecondary = VaultOnIndigoLight,
    secondaryContainer = VaultIndigoContainerLight,
    onSecondaryContainer = VaultOnIndigoContainerLight,
    tertiary = VaultMintTertiaryLight,
    onTertiary = VaultOnMintLight,
    tertiaryContainer = VaultMintContainerLight,
    onTertiaryContainer = VaultOnMintContainerLight,
    background = VaultBgLight,
    onBackground = VaultOnSurfaceLight,
    surface = VaultSurfaceLight,
    onSurface = VaultOnSurfaceLight,
    surfaceVariant = VaultSurfaceVariantLight,
    onSurfaceVariant = VaultOnSurfaceVariantLight,
    outline = VaultOutlineLight,
    error = VaultErrorLight,
    errorContainer = VaultErrorContainerLight,
)

val VaultShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun MemoryVaultTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = darkTheme || systemDark
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = VaultShapes,
        content = content,
    )
}
