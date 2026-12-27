package app.duet.mobile.settings

import androidx.datastore.preferences.core.stringPreferencesKey
import kotlin.math.abs
import app.duet.mobile.settings.Part.*

internal enum class Block { ART, TITLE, TOOLS, SEEK, TRANSPORT, FOOTER }

// Logical coordinates. The player can grow but never shrinks tap targets.
internal const val BOARD_W = 320
internal const val BOARD_H = 608
internal data class Slot(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun fits() = width in 48..BOARD_W && height in 48..BOARD_H &&
        x in 0..BOARD_W-width && y in 0..BOARD_H-height
    fun clashes(b: Slot) = x < b.x+b.width && b.x < x+width && y < b.y+b.height && b.y < y+height
    fun centered(cx: Int, cy: Int) = copy(
        x = (cx-width/2).coerceIn(0,BOARD_W-width), y = (cy-height/2).coerceIn(0,BOARD_H-height))
    fun move(dx: Int, dy: Int, snap: Boolean): Slot {
        fun align(v: Int, size: Int, extent: Int): Int {
            if (!snap) return v
            val guide = guides(extent).minBy { abs(it-v-size/2) }
            return if (abs(guide-v-size/2) <= 5) guide-size/2 else (v+4)/8*8
        }
        return centered(align(x+dx,width,BOARD_W)+width/2, align(y+dy,height,BOARD_H)+height/2)
    }
}
internal fun guides(extent: Int) = listOf(extent*382/1000,extent/2,extent*618/1000)

internal enum class Part(val tool: Int = -1, val transport: Int = -1) {
    ART, TITLE, SEEK, DISLIKE(0), LIKE(1), PLAYLIST(2), DOWNLOAD(3), WAVE(4),
    SHARE(5), EQ(6), INFO(7), TIMER(8), MORE, SHUFFLE(transport=0), PREV(transport=1),
    PLAY(transport=2), NEXT(transport=3), REPEAT(transport=4), LYRICS, QUEUE;

    val required get() = this == PLAY || this == MORE || this == TITLE || this == SEEK
    val sizes get() = when (this) {
        ART -> 80..320
        TITLE, SEEK -> 176..320
        else -> 48..88
    }
    fun slot(x: Int, y: Int, size: Int = 48) = Slot(x,y,size,when(this) {
        TITLE -> 72
        SEEK -> 80
        else -> size
    })
}

private fun defaultSlots(): Map<Part,Slot> {
    return mapOf(ART to ART.slot(52,8,216), TITLE to TITLE.slot(0,232,320), SEEK to SEEK.slot(0,368,320),
        DISLIKE to DISLIKE.slot(1,312), LIKE to LIKE.slot(55,312), PLAYLIST to PLAYLIST.slot(109,312),
        DOWNLOAD to DOWNLOAD.slot(163,312), WAVE to WAVE.slot(217,312), MORE to MORE.slot(271,312),
        SHUFFLE to SHUFFLE.slot(0,468), PREV to PREV.slot(58,468), PLAY to PLAY.slot(126,458,68),
        NEXT to NEXT.slot(214,468), REPEAT to REPEAT.slot(272,468),
        LYRICS to LYRICS.slot(32,544), TIMER to TIMER.slot(136,544), QUEUE to QUEUE.slot(240,544))
}

internal data class Studio(
    val free: Boolean = false,
    val blocks: List<Block> = Block.entries.toList(),
    val slots: Map<Part,Slot> = defaultSlots(),
    val variants: Map<Part,Int> = emptyMap(),
    val snap: Boolean = true
) {
    fun valid(): Boolean = blocks.size == Block.entries.size && blocks.toSet() == Block.entries.toSet() &&
        Part.entries.all { !it.required || it in slots } && variants.values.all { it in 0..3 } &&
        slots.all { (id,s) -> s.fits() && s.width in id.sizes && s == id.slot(s.x,s.y,s.width) &&
            slots.none { (other,b) -> id != other && s.clashes(b) } }

    fun place(id: Part, slot: Slot): Studio? {
        val old = slots[id] ?: return null
        if (!slot.fits() || slot.width !in id.sizes || slot != id.slot(slot.x,slot.y,slot.width)) return null
        val candidate = copy(slots = slots + (id to slot))
        if (candidate.valid()) return candidate
        if (old.width != slot.width) return null
        // A full-width strip can be inserted at a row boundary. Other rows
        // move into the old gap, preserving their relative positions and spacing.
        if (old.width == BOARD_W && slot.width == BOARD_W && slot.fits()) {
            val others = slots - id
            val closed = others.mapValues { (_,b) -> if (b.y >= old.y+old.height) b.copy(y=b.y-old.height) else b }
            val stops = (listOf(0,BOARD_H-old.height) + closed.values.flatMap { listOf(it.y,it.y+it.height) })
                .distinct().filter { it in 0..BOARD_H-old.height && abs(it-slot.y) <= old.height/2 }
                .sortedBy { abs(it-slot.y) }
            for (stop in stops) {
                if (closed.values.any { it.y < stop && it.y+it.height > stop }) continue
                val next = closed.mapValues { (_,b) -> if (b.y >= stop) b.copy(y=b.y+old.height) else b }
                return copy(slots = next + (id to slot.copy(y=stop))).takeIf { it.valid() }
            }
        }
        // Drop onto another button to exchange positions, never silently hide a control.
        val other = slots.entries.singleOrNull { (p,b) -> p != id && b.clashes(slot) } ?: return null
        val target = other.value
        if (abs(target.x+target.width/2-slot.x-slot.width/2) > 18 ||
            abs(target.y+target.height/2-slot.y-slot.height/2) > 18) return null
        return copy(slots = slots + (id to old.centered(target.x+target.width/2,target.y+target.height/2)) +
            (other.key to target.centered(old.x+old.width/2,old.y+old.height/2))).takeIf { it.valid() }
    }

    fun toggle(id: Part): Studio? {
        if (id.required) return null
        if (id in slots) return copy(slots = slots-id)
        val initial = defaultSlots()[id] ?: id.slot(0,0)
        fun available(s: Slot) = s.fits() && slots.values.none { it.clashes(s) }
        if (available(initial)) return copy(slots = slots + (id to initial))
        for (size in listOf(initial.width,id.sizes.first).distinct()) {
            val shape = id.slot(0,0,size)
            for (y in (listOf(0) + slots.values.map { it.y+it.height }).sorted())
                for (x in (listOf(0) + slots.values.map { it.x+it.width }).sorted()) {
                    val trial = shape.copy(x=x,y=y)
                    if (available(trial)) return copy(slots = slots + (id to trial))
                }
        }
        return null
    }

    fun encode() = listOf("1", free, snap, blocks.joinToString(",") { it.name },
        slots.entries.joinToString(";") { (k,s) -> "${k.name},${s.x},${s.y},${s.width}" },
        variants.entries.joinToString(";") { (k,v) -> "${k.name},$v" }).joinToString("|")

    companion object {
        val key = stringPreferencesKey("player_studio_v1")
        fun read(raw: String?) = if (raw == null) Studio() else decode(raw) ?: Studio()
        fun decode(raw: String): Studio? = runCatching {
            require(raw.length <= 2048)
            val f = raw.split('|')
            require(f.size == 6 && f[0] == "1")
            val entries = f[4].split(';')
            val layout = Studio(f[1].toBooleanStrict(), f[3].split(',').map(Block::valueOf),
                entries.associate {
                    val a = it.split(',')
                    require(a.size == 4)
                    val id = Part.valueOf(a[0])
                    id to id.slot(a[1].toInt(),a[2].toInt(),a[3].toInt())
                },
                f[5].split(';').filter(String::isNotBlank).associate {
                    Part.valueOf(it.substringBefore(',')) to it.substringAfter(',').toInt()
                }, f[2].toBooleanStrict())
            require(layout.slots.size == entries.size && layout.valid())
            layout
        }.getOrNull()
    }
}

internal data class StudioDraft(val layout: Studio, val transport: ControlOrder, val tools: ControlOrder) {
    fun encode() = listOf(layout.encode(),transport.encode(),tools.encode()).joinToString("/")
    companion object {
        fun from(p: ScreenPrefs) = StudioDraft(p.studio,p[ControlSet.TRANSPORT],p[ControlSet.TOOLS])
        fun read(raw: String): StudioDraft {
            val f = raw.split('/')
            return StudioDraft(Studio.read(f.getOrNull(0)),ControlSet.TRANSPORT.read(f.getOrNull(1)),ControlSet.TOOLS.read(f.getOrNull(2)))
        }
    }
}
