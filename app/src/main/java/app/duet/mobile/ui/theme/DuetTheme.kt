package app.duet.mobile.ui.theme

import androidx.compose.foundation.shape.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import app.duet.mobile.core.Source

internal val gold = Color(0xFFFFCF78)
internal val blue = Color(0xFF91BDFF)
internal val mint = Color(0xFF6EE7B7)
internal val sky = Color(0xFFB7ADF9)
internal val sub = Color(0xFFA8A9BC)
internal val paper = Color(0xFF101118)
internal val panel = Color(0xFF1E202C)
internal val rounded = RoundedCornerShape(18.dp)
internal val Source.tint get() = when (this) {
    Source.VK -> blue
    Source.YANDEX -> gold
    Source.LOCAL -> mint
}
