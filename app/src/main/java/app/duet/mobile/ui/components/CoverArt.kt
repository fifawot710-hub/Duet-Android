package app.duet.mobile.ui.components

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.ui.theme.*
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.Source
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.tint

@Composable
internal fun CoverArt(
    coverUrl: String?,
    source: Source?,
    size: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    enabled: Boolean = true,
    showSourceBadge: Boolean = false,
    label: String? = null
) {
    val context = LocalContext.current
    var bitmap by remember(coverUrl) { mutableStateOf<Bitmap?>(CoverCache.peek(coverUrl)) }
    LaunchedEffect(coverUrl) {
        if (bitmap == null && !coverUrl.isNullOrBlank()) {
            bitmap = CoverCache.load(context, coverUrl)
        }
    }

    val shape = RoundedCornerShape(cornerRadius)
    val isLarge = size == 0.dp || size >= 100.dp
    Box(
        modifier = modifier
            .then(if (size > 0.dp) Modifier.size(size) else Modifier)
            .clip(shape)
            .alpha(if (enabled) 1f else 0.4f)
            .background((source?.tint ?: sky).copy(alpha = 0.14f))
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        val loaded = LocalDemoCover.current ?: bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
            if (showSourceBadge && source != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(if (isLarge) 8.dp else 2.dp)
                        .background(paper.copy(alpha = 0.85f), RoundedCornerShape(if (isLarge) 8.dp else 6.dp))
                        .padding(horizontal = if (isLarge) 8.dp else 4.dp, vertical = if (isLarge) 3.dp else 1.dp)
                ) {
                    Text(
                        when (source) {
                            Source.VK -> "VK"
                            Source.YANDEX -> appText(R.string.msg_yandex_initial)
                            Source.LOCAL -> "♫"
                        },
                        color = source.tint,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (isLarge) 12.sp else 9.sp,
                        lineHeight = if (isLarge) 14.sp else 10.sp
                    )
                }
            }
        } else {
            val badgeText = when (source) {
                Source.VK -> "VK"
                Source.YANDEX -> appText(R.string.msg_yandex_initial)
                Source.LOCAL -> "♫"
                null -> "♪"
            }
            Text(
                badgeText,
                color = source?.tint ?: sky,
                fontWeight = FontWeight.Bold,
                fontSize = if (isLarge) 48.sp else 16.sp
            )
        }
    }
}
