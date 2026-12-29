package dev.pidesk.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Light Fallback Palette (M3 Tonal Surfaces)
val primaryLight = Color(0xFF0A66D6)
val onPrimaryLight = Color(0xFFFFFFFF)
val primaryContainerLight = Color(0xFFD6E6FC)
val onPrimaryContainerLight = Color(0xFF001D3D)

val secondaryLight = Color(0xFF486271)
val onSecondaryLight = Color(0xFFFFFFFF)
val secondaryContainerLight = Color(0xFFD4E5F2)
val onSecondaryContainerLight = Color(0xFF0E2532)

val tertiaryLight = Color(0xFF7C3AED)
val onTertiaryLight = Color(0xFFFFFFFF)
val tertiaryContainerLight = Color(0xFFEDE2FF)
val onTertiaryContainerLight = Color(0xFF28005E)

val errorLight = Color(0xFFBA1A1A)
val onErrorLight = Color(0xFFFFFFFF)
val errorContainerLight = Color(0xFFFFDAD6)
val onErrorContainerLight = Color(0xFF410002)

val canvasLight = Color(0xFFF5F7FB)
val surfaceContainerLowestLight = Color(0xFFFFFFFF)
val surfaceContainerLowLight = Color(0xFFFAFBFD)
val surfaceContainerLight = Color(0xFFF0F3F8)
val surfaceContainerHighLight = Color(0xFFE8ECF4)
val surfaceContainerHighestLight = Color(0xFFE0E5EE)
val outlineLight = Color(0xFF727B8A)
val borderLight = Color(0xFFC8D0DE)
val onSurfaceLight = Color(0xFF141923)
val onSurfaceVariantLight = Color(0xFF515B6C)

// Dark Fallback Palette (M3 Tonal Surfaces)
val primaryDark = Color(0xFF7BB8FF)
val onPrimaryDark = Color(0xFF00315F)
val primaryContainerDark = Color(0xFF194375)
val onPrimaryContainerDark = Color(0xFFD6E6FC)

val secondaryDark = Color(0xFFB0CADC)
val onSecondaryDark = Color(0xFF1B3342)
val secondaryContainerDark = Color(0xFF2E4757)
val onSecondaryContainerDark = Color(0xFFD4E5F2)

val tertiaryDark = Color(0xFFC9A6FF)
val onTertiaryDark = Color(0xFF3E1085)
val tertiaryContainerDark = Color(0xFF54289C)
val onTertiaryContainerDark = Color(0xFFEDE2FF)

val errorDark = Color(0xFFFFB4AB)
val onErrorDark = Color(0xFF690005)
val errorContainerDark = Color(0xFF93000A)
val onErrorContainerDark = Color(0xFFFFDAD6)

val canvasDark = Color(0xFF0D1117)
val surfaceContainerLowestDark = Color(0xFF090C11)
val surfaceContainerLowDark = Color(0xFF141922)
val surfaceContainerDark = Color(0xFF1A202B)
val surfaceContainerHighDark = Color(0xFF212836)
val surfaceContainerHighestDark = Color(0xFF2A3242)
val outlineDark = Color(0xFF8B95A8)
val borderDark = Color(0xFF323C4E)
val onSurfaceDark = Color(0xFFE8EDF5)
val onSurfaceVariantDark = Color(0xFF9AA7BC)

@Immutable
data class PiSemanticColors(
    val ok: Color,
    val warn: Color,
    val critical: Color,
    val info: Color,
    val accentPurple: Color,
    val accentTeal: Color,
    val accentOrange: Color
)

val LightPiSemanticColors = PiSemanticColors(
    ok = Color(0xFF15803D),
    warn = Color(0xFFB45309),
    critical = Color(0xFFDC2626),
    info = Color(0xFF1D4ED8),
    accentPurple = Color(0xFF7C3AED),
    accentTeal = Color(0xFF0F766E),
    accentOrange = Color(0xFFC2410C)
)

val DarkPiSemanticColors = PiSemanticColors(
    ok = Color(0xFF4ADE80),
    warn = Color(0xFFFBBF24),
    critical = Color(0xFFF87171),
    info = Color(0xFF60A5FA),
    accentPurple = Color(0xFFC084FC),
    accentTeal = Color(0xFF2DD4BF),
    accentOrange = Color(0xFFFB923C)
)

// Semantic Accents (legacy constants kept for compatibility)
val PiBlue = Color(0xFF2563EB)
val PiGreen = Color(0xFF16A34A)
val PiAmber = Color(0xFFD97706)
val PiRed = Color(0xFFDC2626)
val PiPurple = Color(0xFF9333EA)
val PiTeal = Color(0xFF0D9488)
val PiOrange = Color(0xFFEA580C)

// Dark Log Terminal Console (used in both Light & Dark modes)
val TerminalBg = Color(0xFF11151C)
val TerminalHeaderBg = Color(0xFF181D27)
val TerminalTimestamp = Color(0xFF8A96AB)
val TerminalText = Color(0xFFE6EDF5)
val TerminalWarn = Color(0xFFFACC5C)
val TerminalError = Color(0xFFFF7A73)
