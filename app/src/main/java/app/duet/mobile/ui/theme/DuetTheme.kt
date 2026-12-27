package app.duet.mobile.ui.theme

import androidx.compose.foundation.shape.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import app.duet.mobile.core.Source

import androidx.compose.runtime.*
import app.duet.mobile.settings.*

internal val LocalScreens = staticCompositionLocalOf { ScreenPrefs() }
internal val LocalDesign = staticCompositionLocalOf { ThemeDraft() }
internal val LocalSeed = compositionLocalOf<Int?> { null }
internal val LocalPaint = staticCompositionLocalOf<EditorPalette?> { null }
internal val screens @Composable get() = LocalScreens.current
internal val design @Composable get() = LocalDesign.current
internal val ink @Composable get() = LocalDuetColors.current.text
internal val gold @Composable get() = LocalDuetColors.current.yandex
internal val blue @Composable get() = LocalDuetColors.current.vk
internal val mint @Composable get() = LocalDuetColors.current.local
internal val sky @Composable get() = LocalDuetColors.current.link
internal val sub @Composable get() = LocalDuetColors.current.muted
internal val paper @Composable get() = LocalDuetColors.current.background
internal val panel @Composable get() = LocalDuetColors.current.surface
internal val raised @Composable get() = LocalDuetColors.current.raised
internal val alertInk @Composable get() = LocalDuetColors.current.error
internal val rounded @Composable get() = RoundedCornerShape(design.radius(Param.CARD).dp)
internal val Source.tint @Composable get() = when (this) {
    Source.VK -> blue
    Source.YANDEX -> gold
    Source.LOCAL -> mint
}
