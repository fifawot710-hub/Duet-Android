package app.duet.mobile.ui.settings

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.settings.Param.*
import app.duet.mobile.ui.components.controlledSliderState
import app.duet.mobile.ui.theme.*
import kotlinx.coroutines.delay

private val names = listOf(R.string.sample_a, R.string.sample_b, R.string.sample_c)
private val artists = listOf("Mira Vale", "Northline", "Arco Bay")
private val lengths = listOf(214,183,257)
private val sources = listOf(R.string.source_ya, R.string.source_vk, R.string.source_local)
private val typefaces = listOf(0, R.font.roboto, R.font.robotoflex, R.font.inter, R.font.manrope)
private val symbols = listOf(R.font.rounded, R.font.outlined, R.font.sharp)

@Composable
private fun variableFont(id: Int, weight: Int, width: Int? = null, filled: Boolean? = null): FontFamily =
    remember(id, weight, width, filled) {
        if (id == 0) FontFamily.SansSerif else {
            val axes = listOfNotNull(
                FontVariation.weight(weight),
                width?.let { FontVariation.width(it.toFloat()) },
                filled?.let { FontVariation.Setting("FILL", if (it) 1f else 0f) }
            )
            FontFamily(Font(id, weight = FontWeight(weight),
                variationSettings = FontVariation.Settings(*axes.toTypedArray())))
        }
    }

@Composable
internal fun ThemeDraft.sampleType(size: Int, font: Param = FONT, bold: Boolean = false): TextStyle {
    val index = get(font).takeIf { it >= 0 } ?: get(FONT)
    val weight = get(WEIGHT) + if (bold) 100 else 0
    val scaled = size * get(SIZE) / 100f
    val family = LocalFace.current?.takeIf { font == FONT || get(font) < 0 }
        ?: variableFont(typefaces[index], weight, get(WIDTH).takeIf { index == 2 })
    return TextStyle(fontFamily = family,
        fontWeight = FontWeight(weight), fontSize = scaled.sp, lineHeight = (scaled * get(LINE)/100f).sp)
}

@Composable
internal fun ThemeDraft.Symbol(code: Int, color: Color, active: Boolean = false, sizeDp: Int = get(ICON)) {
    val fill = when (get(FILL)) { 0 -> active; 1 -> true; else -> false }
    val weight = get(STROKE)
    val family = variableFont(symbols[get(STYLE)], weight, filled = fill)
    val size = with(androidx.compose.ui.platform.LocalDensity.current) { sizeDp.dp.toSp() }
    Text(code.toChar().toString(), Modifier.clearAndSetSemantics {}, color = color, fontSize = size,
        fontFamily = family, fontWeight = FontWeight(weight), lineHeight = size, maxLines = 1)
}

internal fun ThemeDraft.duration(key: Param): Int {
    if (get(ECONOMY) == 1 || get(key) == 0) return 0
    return listOf(0, 80, 175, 300)[get(ANIMATION)] * 100 / get(SPEED)
}

@Composable
private fun ThemeDraft.Action(label: Int, code: Int, tint: Color, active: Boolean = false,
                              background: Color = Color.Transparent, perform: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val description = stringResource(label)
    val heart = code == 0xe87d
    val time = duration(if (heart) HEART else PRESS)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(when {
        time == 0 -> 1f
        pressed -> .8f
        active && heart -> 1.18f
        active -> 1.08f
        else -> 1f
    },
        if (time == 0) snap() else spring(dampingRatio = 1f - get(BOUNCE)*.007f,
            stiffness = 110000f / time), label = "button")
    IconButton(interactionSource = source, onClick = {
        perform()
        if (get(HAPTIC) == 1) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }, modifier = Modifier.size(48.dp).semantics {
        contentDescription = description
        if (code == 0xe87d || code == 0xe5d2 || code == 0xe405) selected = active
    }
        .background(background, RoundedCornerShape(radius(BUTTON).dp))) {
        Box(Modifier.scale(scale)) { Symbol(code, tint, active) }
    }
}

private fun Modifier.sampleBox(d: ThemeDraft, radiusKey: Param, color: Color, outline: Color): Modifier = with(d) {
    val shape = RoundedCornerShape(radius(radiusKey).dp)
    val depth = if (get(ECONOMY) == 1) 0 else get(SHADOW)
    val box = this@sampleBox.fillMaxWidth().shadow(depth.dp, shape).clip(shape).background(color)
    if (get(BORDER) == 0) box else box.border(get(BORDER).dp, outline, shape)
}

@Composable
internal fun DesignSample(d: ThemeDraft, section: Int = -1) {
    val night = d.isNight()
    val wallpaper = wallpaperSeed()
    // Font, shape and motion drags do not change the color calculations.
    val palette = remember(d.preset, night, wallpaper, d.light, d.dark, d[MODE], d[SEED],
        d[WALL], d[WARMTH], d[SATURATION], d[CONTRAST], d[OPACITY]) {
        val p = d.palette(night, wallpaper)
        if (p.conflicts.isEmpty()) p else d.copy(light = emptyMap(), dark = emptyMap()).palette(night, wallpaper)
    }
    DuetAppearance(d.preset, night, palette.colors) {
        when (section) {
            1, 2, 4 -> Surface(color = palette.colors.raised, contentColor = palette.colors.text,
                shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    when (section) {
                        1 -> d.FontSample(palette.colors)
                        2 -> d.SymbolSample(palette.colors)
                        else -> d.MotionSample(palette.colors)
                    }
                }
            }
            else -> d.SampleBody(palette, section >= 0)
        }
    }
}

internal fun Modifier.sampleMarquee(d: ThemeDraft): Modifier = with(d) {
    if (get(SCROLL) == 0 || get(ANIMATION) == 0 || get(ECONOMY) == 1 ||
        !android.animation.ValueAnimator.areAnimatorsEnabled()) return@with this@sampleMarquee
    this@sampleMarquee.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = get(DELAY),
        repeatDelayMillis = get(DELAY), velocity = get(VELOCITY).dp)
}

@Composable
private fun ThemeDraft.FontSample(c: DuetColors) {
    Text(stringResource(R.string.font_sample_heading), style = sampleType(get(HEADING), TITLEFONT, true),
        maxLines = 2, overflow = TextOverflow.Ellipsis)
    val marquee = Modifier.sampleMarquee(this)
    Text(stringResource(R.string.font_sample_long), marquee, maxLines = 1,
        style = sampleType(get(TITLE), TITLEFONT, true), overflow = TextOverflow.Ellipsis)
    Text(artists.first(), color = c.muted, style = sampleType(get(ARTIST), ARTISTFONT), maxLines = 1)
    Text(stringResource(R.string.sc_two_lines), style = sampleType(16))
    if (get(SCROLL) == 1 && marquee == Modifier) {
        Text(stringResource(R.string.sample_motion_off), color = c.muted)
    }
}

@Composable
internal fun ThemeDraft.SymbolSample(c: DuetColors) {
    // Keep an actual-size row and magnify corners for comparing the families.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Symbol(0xe8b6, c.text)
        Symbol(0xe045, c.link)
        Symbol(0xe037, c.link, true)
        Symbol(0xe044, c.link)
        Symbol(0xe8b8, c.text)
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        symbols.indices.forEach { index ->
            val current = index == get(STYLE)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                edit(STYLE, index).edit(ICON, 36).Symbol(0xe044, if (current) c.link else c.muted, true)
                Text(listOf("Rounded", "Outlined", "Sharp")[index], color = if (current) c.link else c.muted,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1)
                if (current) Box(Modifier.size(32.dp, 3.dp).background(c.link))
            }
        }
    }
}

@Composable
private fun ThemeDraft.MotionSample(c: DuetColors) {
    var replay by remember { mutableIntStateOf(0) }
    var liked by remember { mutableStateOf(false) }
    val time = duration(PRESS)
    val bounce = get(BOUNCE)
    val progress = remember { Animatable(0f) }
    val enabled = time > 0 && android.animation.ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(enabled, time, bounce, replay) {
        if (!enabled) {
            progress.snapTo(if (replay % 2 == 0) 0f else 1f)
        } else {
            delay(100)
            progress.snapTo(0f)
            progress.animateTo(1f, spring(dampingRatio = 1f - bounce * .007f,
                stiffness = 110000f / time))
        }
    }
    val haptic = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
        replay++
        if (get(HAPTIC) == 1) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.sample_motion_again), Modifier.weight(1f), color = c.link)
        BoxWithConstraints(Modifier.weight(1f)) {
            val travel = (maxWidth - 44.dp).coerceAtLeast(0.dp) * .68f
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((travel * progress.value).roundToPx(), 0) }
                .size(44.dp).background(c.accent, RoundedCornerShape(radius(BUTTON).dp)),
                contentAlignment = Alignment.Center) { Symbol(0xe037, c.onAccent, true) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Action(if (liked) R.string.sample_unlike else R.string.sample_like,0xe87d,
            if (liked) c.link else c.muted, liked) { liked = !liked }
        Crossfade(replay % 3, animationSpec = tween(duration(ART)), label = "demo art") {
            Artwork(it, Modifier.size(40.dp).clip(RoundedCornerShape(radius(COVER).dp)))
        }
        key(replay) {
            val reveal = remember { Animatable(0f) }
            val listTime = duration(LIST)
            LaunchedEffect(listTime) { reveal.animateTo(1f, tween(listTime)) }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp).graphicsLayer { alpha = reveal.value },
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(3) { Box(Modifier.fillMaxWidth(1f - it * .14f).height(5.dp).background(c.link)) }
            }
        }
    }
    if (!enabled) Text(stringResource(R.string.sc_press_off), color = c.muted)
}

@Composable
private fun ThemeDraft.SampleBody(p: EditorPalette, compact: Boolean) {
    val c = p.colors
    var index by rememberSaveable { mutableIntStateOf(0) }
    var seconds by rememberSaveable { mutableIntStateOf(68) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var liked by rememberSaveable { mutableIntStateOf(1) }
    var menu by remember { mutableStateOf(false) }
    var covers by rememberSaveable { mutableStateOf(true) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var full by rememberSaveable { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val gap = get(GAP).dp
    val pad = get(PADDING).dp
    fun select(i: Int) { if (index != i) { index = i; seconds = 0 } }
    LaunchedEffect(playing,index) {
        while (playing) { delay(1000); seconds = (seconds+1) % lengths[index] }
    }
    val isFull = full && !compact
    val hint = stringResource(if (isFull) R.string.sample_reduce else R.string.sample_expand)
    val small = sampleType(12)
    val title = sampleType(get(TITLE),TITLEFONT,true)
    val byline = sampleType(get(ARTIST),ARTISTFONT)
    val mark = 1 shl index
    val heart = liked and mark != 0
    val artSize = if (isFull) 146.dp else 42.dp
    val artShape = RoundedCornerShape(radius(COVER).dp)
    val marquee = Modifier.sampleMarquee(this)
    Surface(color = c.background, contentColor = c.text, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(if (compact) 6.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap)) {
            if (!compact) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (isFull) R.string.sample_to_list else R.string.sample_switch),
                        Modifier.weight(1f).clip(rounded).clickable { full = !full }.heightIn(min = 48.dp)
                            .padding(10.dp), style = sampleType(14, bold = true), color = c.link)
                    Box {
                        Action(R.string.sample_options,0xe5d4,c.link) { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
                            containerColor = p[PaintRole.MENU]) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.sample_covers), color = c.text) },
                                trailingIcon = { Switch(checked = covers, onCheckedChange = null) },
                                onClick = { covers = !covers; menu = false })
                            DropdownMenuItem(text = { Text(stringResource(R.string.sample_filter), color = c.text) },
                                onClick = { full = false; filter = ""; menu = false })
                        }
                    }
                }
                if (!isFull && filter != null) OutlinedTextField(
                    value = filter.orEmpty(), onValueChange = { filter = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.sample_filter)) },
                    trailingIcon = { Action(R.string.close,0xe5cd,c.link) { filter = null } })
                AnimatedVisibility(!isFull, enter = fadeIn(tween(duration(LIST))),
                    exit = fadeOut(tween(duration(TRANSITION)))) {
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        val query = filter.orEmpty().trim()
                        var found = false
                        names.forEachIndexed { i, id ->
                            val name = stringResource(id)
                            if (!name.contains(query,true) && !artists[i].contains(query,true)) return@forEachIndexed
                            found = true
                            val current = i == index
                            Row(Modifier.sampleBox(this@SampleBody, CARD, if (current) c.selected else c.surface, c.muted)
                                .selectable(current, role = Role.RadioButton) { select(i) }
                                .heightIn(min = 48.dp).padding(pad),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(gap)) {
                                if (covers) Artwork(i, Modifier.size(42.dp).clip(artShape))
                                Column(Modifier.weight(1f)) {
                                    Text(name, marquee, style = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(artists[i], style = byline)
                                    Text(stringResource(sources[i]), style = small,
                                        color = listOf(c.yandex,c.vk,c.local)[i])
                                }
                                if (current) Symbol(0xe5ca,c.link,true)
                                else Text(stringResource(R.string.sample_time,lengths[i]/60,lengths[i]%60),style = small,color = c.muted)
                            }
                        }
                        if (!found) Text(stringResource(R.string.sample_empty), color = c.muted)
                    }
                }
            }
            Column(Modifier.sampleBox(this@SampleBody, MINI,c.raised,c.muted).animateContentSize(tween(duration(EXPAND))).padding(pad),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (isFull && covers) Crossfade(index,animationSpec = tween(duration(ART)),label = "cover") {
                    Artwork(it, Modifier.size(artSize).clip(artShape))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).then(if (compact) Modifier else Modifier
                        .clickable(onClickLabel = hint) { full = !full }.heightIn(min = 48.dp))) {
                        Text(stringResource(names[index]), marquee, style = if (isFull) sampleType(get(HEADING),TITLEFONT,true) else title,
                            maxLines = if (isFull) 2 else 1, overflow = TextOverflow.Ellipsis)
                        Text(artists[index], style = byline, color = c.muted, maxLines = 1)
                    }
                    Action(if (heart) R.string.sample_unlike else R.string.sample_like,0xe87d,
                        if (heart) p[PaintRole.LIKE] else p[PaintRole.IDLE], heart) { liked = liked xor mark }
                    if (!isFull) PlayButton(playing, c) { playing = !playing }
                }
                if (isFull) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Action(R.string.sample_previous,0xe045,c.link) { select((index+2)%3) }
                    PlayButton(playing, c) { playing = !playing }
                    Action(R.string.sample_next,0xe044,c.link) { select((index+1)%3) }
                }
                val desc = stringResource(R.string.sample_progress)
                val time = stringResource(R.string.sample_time,seconds/60,seconds%60)
                Slider(state = controlledSliderState(seconds.toFloat(),0f..lengths[index].toFloat()),
                    onValueChange = { seconds = it.toInt() },
                    onValueChangeFinished = { if (get(SEEK) == 1) haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                    colors = SliderDefaults.colors(thumbColor = p[PaintRole.TRACK], activeTrackColor = p[PaintRole.TRACK],
                        inactiveTrackColor = c.muted.copy(alpha = .45f)),
                    modifier = Modifier.semantics { contentDescription = desc; stateDescription = time })
                if (!compact) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(time, style = small, color = c.muted)
                    Text(stringResource(R.string.sample_time,lengths[index]/60,lengths[index]%60),style = small,color = c.muted)
                }
            }
            if (!compact) Row(Modifier.sampleBox(this@SampleBody, BAR,p[PaintRole.NAV],c.muted), horizontalArrangement = Arrangement.SpaceEvenly) {
                Action(R.string.sample_library,0xe5d2,if (!full) c.link else p[PaintRole.IDLE],!full) { full = false }
                Action(R.string.sample_player,0xe405,if (full) c.link else p[PaintRole.IDLE],full) { full = true }
            }
        }
    }
}

@Composable
private fun ThemeDraft.PlayButton(playing: Boolean, c: DuetColors, click: () -> Unit) {
    Action(if (playing) R.string.sample_pause else R.string.sample_play,
        if (playing) 0xe034 else 0xe037, c.onAccent, playing, c.accent, click)
}
