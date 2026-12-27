package app.duet.mobile.ui.player

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.ui.theme.*
import kotlin.math.roundToInt

internal class BoardEditor(
    val selection: Part, val select: (Part) -> Unit, val commit: (Studio?) -> Unit
)
internal val LocalBoardEditor = compositionLocalOf<BoardEditor?> { null }

@Composable
internal fun StudioBoard(studio: Studio, content: @Composable (Part,Int) -> Unit) {
    val editor = LocalBoardEditor.current
    val current by rememberUpdatedState(editor)
    val names = stringResource(R.string.st_parts).split(',')
    val edge = sky
    val bad = alertInk
    val line = sub
    var drag by remember(studio) { mutableStateOf<Pair<Part,Slot>?>(null) }
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment = Alignment.TopCenter) {
        val scale = (maxWidth.value / BOARD_W).coerceIn(1f,1.2f)
        val unit = LocalDensity.current.density * scale
        val wide = maxWidth.value < BOARD_W
        val outer = if (wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier
        Box(outer.width((BOARD_W*scale).dp).height((BOARD_H*scale).dp)
            .background(if (screens[ScreenOpt.BG] != 0 || screens[ScreenOpt.LAYOUT] == 2) panel else paper,rounded)) {
            if (editor != null && studio.snap) Canvas(Modifier.matchParentSize()) {
                for (x in guides(BOARD_W)) drawLine(line.copy(.32f), Offset(x*unit,0f),Offset(x*unit,size.height))
                for (y in guides(BOARD_H)) drawLine(line.copy(.32f), Offset(0f,y*unit),Offset(size.width,y*unit))
            }
            fun frame(s: Slot) = Modifier.offset((s.x*scale).dp,(s.y*scale).dp)
                .size((s.width*scale).dp,(s.height*scale).dp)
            val shape = RoundedCornerShape(14.dp)
            for ((id,s) in studio.slots.entries.sortedBy { it.value.y*BOARD_W + it.value.x }) key(id) {
                val selected = editor?.selection == id
                Box(frame(s).clipToBounds(),contentAlignment = Alignment.Center) {
                    Box(if (editor == null) Modifier else Modifier.clearAndSetSemantics {},
                        contentAlignment = Alignment.Center) {
                        content(id,(s.width*scale).toInt())
                    }
                    if (editor != null) {
                        Box(Modifier.matchParentSize()
                            .border(if (selected) 2.dp else 1.dp, if (selected) edge else line.copy(.32f),shape)
                            .semantics { contentDescription = names[id.ordinal]; this.selected = selected }
                            .pointerInput(studio,id,unit) {
                                var sum = Offset.Zero
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        current?.select?.invoke(id)
                                        sum = Offset.Zero
                                        drag = id to s
                                    },
                                    onDragCancel = { drag = null },
                                    onDragEnd = {
                                        val last = drag
                                        drag = null
                                        if (last != null) current?.commit?.invoke(studio.place(id,last.second))
                                    }
                                ) { change, delta ->
                                    change.consume()
                                    sum += delta
                                    drag = id to s.move((sum.x/unit).roundToInt(),(sum.y/unit).roundToInt(),studio.snap)
                                }
                            }.clickable { editor.select(id) })
                    }
                }
            }
            drag?.let { (id,pos) ->
                val pending = studio.place(id,pos)
                val color = if (pending != null) edge else bad
                pending?.slots?.forEach { (other,slot) ->
                    if (other != id && slot != studio.slots[other]) Box(frame(slot).border(1.dp,edge,shape))
                }
                Box(frame(pending?.slots?.get(id) ?: pos).background(color.copy(.35f),shape).border(2.dp,color,shape))
            }
        }
    }
}
