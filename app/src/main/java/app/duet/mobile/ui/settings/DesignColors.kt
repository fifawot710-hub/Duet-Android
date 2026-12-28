package app.duet.mobile.ui.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.settings.Param.*
import app.duet.mobile.ui.theme.*
import kotlin.math.*

internal val swatches = listOf(
    0x0a84ff,0x4055e5,0x635bff,0x854de5,0xb258d9,0xd956bb,
    0xf35186,0xe73953,0xe55c35,0xf78735,0xf4af24,0xffcf78,
    0xa2c632,0x71b442,0x30ac63,0x0aa57d,0x19bca6,0x0ba3b0,
    0x38bdf8,0x227ab4,0x64879c,0x93786b,0x787781,0xb7adf9
)
private fun Int.hex() = "%06X".format(this and 0xffffff)
private fun Int.rgb() = Color(this or 0xff000000.toInt())

internal fun backgroundChoices(night: Boolean) = if (night)
    listOf(0x0b0b0d, 0x1b1b1f, 0x141923, 0x201723, 0x211a16)
else listOf(0xf2f5fb, 0xf6f5f4, 0xfff3e4, 0xfff0f3, 0xfff9df)

internal fun accentChoices(night: Boolean) = if (night)
    listOf(0x96c5ff, 0xb9baff, 0xd4acff, 0xffadd3, 0xffaba5,
        0xffbd86, 0xffdc70, 0xa2e795, 0x63dfc5, 0x7adcf5)
else listOf(0x0752aa, 0x4337a1, 0x712c9d, 0x952558, 0xa32432,
    0x903c0b, 0x745100, 0x295c24, 0x005d53, 0x00546d)

@Composable
internal fun SwatchGrid(colors: List<Int>, chosen: Int?, quick: Boolean = false, pick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = if (quick) Arrangement.SpaceEvenly else Arrangement.Center,
        maxItemsInEachRow = if (quick) 5 else Int.MAX_VALUE, modifier = Modifier.fillMaxWidth()) {
        colors.forEachIndexed { index, rgb ->
            val desc = stringResource(R.string.palette_pos, index + 1)
            Box(Modifier.size(48.dp).clickable { pick(rgb) }.semantics {
                contentDescription = "$desc #${rgb.hex()}"; selected = chosen == rgb
            }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).background(rgb.rgb(), CircleShape).border(1.dp, sub, CircleShape))
                if (chosen == rgb) {
                    Box(Modifier.size(46.dp).border(2.dp, ink, CircleShape))
                    Text("✓",color = if (rgb.rgb().luminance() > .18f) Color.Black else Color.White)
                }
            }
        }
    }
}

@Composable
internal fun ColorTools(d: ThemeDraft, night: Boolean, change: (ThemeDraft) -> Unit, seedTarget: Boolean, focus: PaintRole?) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(focus != null && focus != PaintRole.BG) }
    var custom by rememberSaveable { mutableStateOf(seedTarget || focus == PaintRole.BG) }
    val oled = night && d[MODE] == 3
    val wallpaper = wallpaperSeed()
    val scheme = remember(d, night, wallpaper) { d.palette(night, wallpaper) }
    val prefix = if (night) "d" else "l"
    val overrides = if (night) d.dark else d.light
    val paletteSource = when {
        screens[ScreenOpt.DYNAMIC] == 2 && screens.frozen != null -> R.string.sc_frozen
        screens[ScreenOpt.DYNAMIC] == 2 -> R.string.sc_dynamic_hint
        d[WALL] == 1 && wallpaper != null -> R.string.sc_system_hint
        else -> R.string.sc_base_hint
    }
    Text(stringResource(paletteSource), color = sub)
    if (overrides.isNotEmpty()) Text(stringResource(R.string.sc_overrides), color = sub)
    val bg = scheme[PaintRole.BG].toArgb() and 0xffffff
    fun seed(rgb: Int?) = change(d.edit(SEED, rgb).edit(WALL, 0))
    Text(stringResource(R.string.sc_background), style = MaterialTheme.typography.titleMedium)
    if (oled) Text(stringResource(R.string.sc_oled))
    else SwatchGrid(backgroundChoices(night),bg) { change(d.paint(night,PaintRole.BG,it)) }
    val accent = scheme.colors.accent
    val contrast = contrastOf(accent,scheme.colors.background)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.sc_accent), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Box(Modifier.size(24.dp).background(accent,CircleShape).border(1.dp,sub,CircleShape))
        Text("%.2f:1".format(contrast), color = if (contrast < 4.5f) alertInk else sub)
    }
    val choices = remember(night,bg) {
        accentChoices(night).filter { contrastOf(it.rgb(),bg.rgb()) >= 4.5f }
    }
    val chosen = d[SEED].takeIf { d[WALL] == 0 }
    SwatchGrid(choices,chosen) { seed(it) }
    OutlinedButton(onClick = { custom = !custom }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.sc_more_colors))
    }
    if (custom) {
        if (!oled) ColorRow(stringResource(R.string.sc_background),bg,
            { editing = prefix + PaintRole.BG.name }, { change(d.paint(night,PaintRole.BG,null)) })
        Text(stringResource(R.string.palette_label))
        SwatchGrid(swatches,chosen) { seed(it) }
        Text(stringResource(R.string.sc_applied_accent, (accent.toArgb() and 0xffffff).hex()),
            style = MaterialTheme.typography.bodyMedium, color = sub)
        ColorRow(stringResource(SEED.label), d[SEED], { editing = "seed" }, { seed(null) })
    }
    OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.custom_roles))
    }
    if (expanded) {
        Text(stringResource(if (night) R.string.dark_roles else R.string.light_roles), color = sky)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 288.dp)) {
            items(PaintRole.entries.filterNot { it == PaintRole.BG }.sortedBy { it != focus }, key = { it.name }) { role ->
                val raw = overrides[role]
                val name = (if (role == focus) "→ " else "") + stringResource(role.label)
                ColorRow(if (raw == null) "$name · " + stringResource(R.string.role_inherit) else name,
                    raw ?: (scheme[role].toArgb() and 0xffffff),
                    { editing = prefix + role.name }, { change(d.paint(night,role,null)) })
            }
        }
    }
    editing?.let { key ->
        val role = if (key == "seed") null else PaintRole.valueOf(key.drop(1))
        val dark = key.startsWith("d")
        val color = if (role == null) d[SEED] else scheme[role].toArgb() and 0xffffff
        ColorPicker(stringResource(role?.label ?: SEED.label), color, { editing = null }) {
            if (role == null) seed(it) else change(d.paint(dark, role, it))
            editing = null
        }
    }
}

@Composable
internal fun ColorRow(name: String, rgb: Int, click: () -> Unit, reset: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = click).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(28.dp).background(rgb.rgb(), CircleShape).border(1.dp, sub, CircleShape))
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("#" + rgb.hex(), color = sub, style = MaterialTheme.typography.labelMedium)
        }
        ResetButton(name, reset)
    }
}

@Composable
internal fun ColorPicker(name: String, initial: Int, dismiss: () -> Unit, choose: (Int) -> Unit) {
    var raw by rememberSaveable { mutableStateOf(initial.hex()) }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val rgb = raw.toIntOrNull(16)?.takeIf { raw.length == 6 }
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV((rgb ?: initial).rgb().toArgb(), hsv)
    var hue by rememberSaveable { mutableFloatStateOf(hsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(hsv[1]) }
    var value by rememberSaveable { mutableFloatStateOf(hsv[2]) }
    fun fromRgb(n: Int) {
        raw = n.hex()
        android.graphics.Color.colorToHSV(n.rgb().toArgb(), hsv)
        hue = hsv[0]; saturation = hsv[1]; value = hsv[2]
    }
    fun sync() { raw = android.graphics.Color.HSVToColor(floatArrayOf(hue,saturation,value)).hex() }
    AlertDialog(onDismissRequest = dismiss, title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, modifier = Modifier.weight(1f))
            Box(Modifier.size(42.dp).background((rgb ?: initial).rgb(), CircleShape).border(1.dp, sub, CircleShape))
        }
    }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(raw, { input ->
                raw = input.removePrefix("#").uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                if (raw.length == 6) fromRgb(raw.toInt(16))
            }, singleLine = true, label = { Text("HEX") }, isError = rgb == null)
            if (rgb == null) Text(stringResource(R.string.invalid_hex), color = alertInk)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("HSV", "RGB").forEachIndexed { i, label ->
                    FilterChip(mode == i, onClick = { mode = i }, label = { Text(label) })
                }
            }
            if (mode == 0) {
                val rainbow = remember { Brush.sweepGradient((0..6).map { Color.hsv(it * 60f,1f,1f) }) }
                Canvas(Modifier.size(144.dp).align(Alignment.CenterHorizontally)
                    .pointerInput(Unit) {
                        detectTapGestures { point ->
                            val x = point.x - size.width / 2f
                            val y = point.y - size.height / 2f
                            hue = (atan2(y,x) * 180f / PI.toFloat() + 360f) % 360f
                            saturation = (hypot(x,y) * 2f / size.width).coerceIn(0f,1f)
                            if (value == 0f) value = 1f
                            sync()
                        }
                    }) {
                    drawCircle(rainbow)
                    drawCircle(Brush.radialGradient(listOf(Color.White,Color.Transparent), radius = size.width/2))
                    val theta = hue * PI.toFloat() / 180f
                    val dot = center + Offset(cos(theta),sin(theta)) * (size.width / 2 * saturation)
                    drawCircle(Color.Black, 7.dp.toPx(), dot)
                    drawCircle(Color.White, 4.dp.toPx(), dot)
                }
                ValueRow("H", hue.roundToInt(), 0..360) { hue = it.toFloat(); sync() }
                ValueRow("S", (100*saturation).roundToInt(), 0..100) { saturation = it/100f; sync() }
                ValueRow("V", (100*value).roundToInt(), 0..100) { value = it/100f; sync() }
            } else {
                val n = rgb ?: initial
                listOf("R","G","B").forEachIndexed { index, channel ->
                    val shift = (2-index)*8
                    ValueRow(channel, n shr shift and 255, 0..255) {
                        fromRgb((n and (255 shl shift).inv()) or (it shl shift))
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { rgb?.let(choose) }, enabled = rgb != null) { Text(stringResource(R.string.pick_color)) }
    }, dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.discard)) } })
}
