package app.duet.mobile.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.duet.mobile.settings.Param
import app.duet.mobile.settings.Part
import androidx.compose.runtime.compositionLocalOf
import app.duet.mobile.ui.settings.Symbol
import app.duet.mobile.ui.settings.sampleType

// Shared glyphs from the bundled Material Symbols subsets, not the legacy vectors.
internal enum class MusicSymbol(val code: Int) {
    UNDO(0xe166), REDO(0xe15a), COLLAPSE(0xe5cf), MORE(0xe5d4), QUEUE(0xe03d), PLAY_NEXT(0xe044), APPEND(0xe02e),
    PREVIOUS(0xe045), PLAY(0xe037), PAUSE(0xe034), SHUFFLE(0xe043), REPEAT(0xe040), ONE(0xe041),
    LIKE(0xe87d), UNLIKE(0xf883), DISLIKE(0xe816), PLAYLIST(0xe03b), WAVE(0xe1b8),
    SHARE(0xe80d), EQUALIZER(0xe01d), INFO(0xe88e), TIMER(0xe425), LYRICS(0xec0b),
    ARTIST(0xe01a), ALBUM(0xe019), FIND(0xe8b6), EXTERNAL(0xe895),
    DOWNLOAD(0xe171), DOWNLOADED(0xe9aa), DELETE(0xe872), REMOVE(0xeb80),
    UP(0xe5d8), DOWN(0xe5db), STAR(0xe838), BOOKMARK(0xe866), THUMB(0xe817),
    BROKEN(0xeac2), BLOCK(0xe033), CLOUD(0xe2c0), OFFLINE(0xf000), SEND(0xe6b8),
    CLOCK(0xe192), HOURGLASS(0xe88b), PLUS(0xe147), RADIO(0xe03e), WAVES(0xe176),
    DOTS(0xe5d3), CIRCLE_PLAY(0xe039), CIRCLE_PAUSE(0xe036), SUBTITLES(0xe048),
    TUNE(0xe429), LIST(0xe896), LIBRARY(0xe030), NOTE(0xe405)
}

internal val LocalBoardIconSize = compositionLocalOf<Int?> { null }
internal val LocalPlayerIcons = compositionLocalOf { emptyMap<Part,Int>() }

internal val iconChoices = mapOf(
        Part.LIKE to listOf(MusicSymbol.LIKE,MusicSymbol.STAR,MusicSymbol.THUMB,MusicSymbol.BOOKMARK),
        Part.DISLIKE to listOf(MusicSymbol.DISLIKE,MusicSymbol.BROKEN,MusicSymbol.BLOCK),
        Part.DOWNLOAD to listOf(MusicSymbol.DOWNLOAD,MusicSymbol.CLOUD,MusicSymbol.OFFLINE),
        Part.PLAYLIST to listOf(MusicSymbol.PLAYLIST,MusicSymbol.PLUS,MusicSymbol.APPEND),
        Part.TIMER to listOf(MusicSymbol.TIMER,MusicSymbol.CLOCK,MusicSymbol.HOURGLASS),
        Part.SHARE to listOf(MusicSymbol.SHARE,MusicSymbol.SEND),
        Part.WAVE to listOf(MusicSymbol.WAVE,MusicSymbol.WAVES,MusicSymbol.RADIO),
        Part.MORE to listOf(MusicSymbol.MORE,MusicSymbol.DOTS),
        Part.QUEUE to listOf(MusicSymbol.QUEUE,MusicSymbol.LIST,MusicSymbol.LIBRARY),
        Part.EQ to listOf(MusicSymbol.EQUALIZER,MusicSymbol.TUNE),
        Part.LYRICS to listOf(MusicSymbol.LYRICS,MusicSymbol.SUBTITLES,MusicSymbol.NOTE),
        Part.PLAY to listOf(MusicSymbol.PLAY,MusicSymbol.CIRCLE_PLAY)
    )

internal fun MusicSymbol.customized(choices: Map<Part,Int>): MusicSymbol {
    if (choices.isEmpty()) return this
    if (this == MusicSymbol.PAUSE && choices[Part.PLAY] == 1) return MusicSymbol.CIRCLE_PAUSE
    val part = iconChoices.entries.firstOrNull { it.value.first() == this } ?: return this
    return part.value.getOrNull(choices[part.key] ?: 0) ?: this
}

@Composable
internal fun MusicIcon(
    icon: MusicSymbol, description: String? = null, tint: Color = ink,
    active: Boolean = false, size: Int = LocalBoardIconSize.current ?: design[Param.ICON]
) {
    Box(if (description == null) Modifier else Modifier.semantics { contentDescription = description }) {
        design.Symbol(icon.customized(LocalPlayerIcons.current).code, tint, active, size)
    }
}

@Composable
internal fun TrackActionItem(
    icon: MusicSymbol, label: String, enabled: Boolean = true, onClick: () -> Unit
) {
    // Inset the content, not the touch target. Long labels can wrap at large font scales.
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 28.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        MusicIcon(icon, tint = if (enabled) sky else sub)
        Text(label, Modifier.weight(1f), color = if (enabled) ink else sub, style = design.sampleType(17))
    }
}
