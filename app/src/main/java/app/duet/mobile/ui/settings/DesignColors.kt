package app.duet.mobile.ui.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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

@Composable
internal fun ColorTools(d: ThemeDraft, night: Boolean, change: (ThemeDraft) -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val wallpaper = wallpaperSeed()
    val scheme = remember(d, night, wallpaper) { d.palette(night, wallpaper) }
    fun seed(rgb: Int?) = change(d.edit(SEED, rgb).edit(WALL, 0))
    Text(stringResource(R.string.palette_label), style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
        swatches.forEachIndexed { index, rgb ->
            val desc = stringResource(R.string.palette_pos, index + 1)
            val chosen = d[WALL] == 0 && d[SEED] == rgb
            Box(Modifier.size(48.dp).clickable { seed(rgb) }.semantics {
                contentDescription = "$desc #${rgb.hex()}"; selected = chosen
            }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).background(rgb.rgb(), CircleShape))
                if (chosen) Box(Modifier.size(46.dp).border(2.dp, Color.White, CircleShape))
            }
        }
    }
    ColorRow(stringResource(SEED.label), d[SEED], { editing = "seed" }, { seed(null) })
    OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.custom_roles))
    }
    if (expanded) {
        Text(stringResource(if (night) R.string.dark_roles else R.string.light_roles), color = sky)
        PaintRole.entries.forEach { role ->
            val raw = (if (night) d.dark else d.light)[role]
            val name = stringResource(role.label)
            ColorRow(if (raw == null) "$name · " + stringResource(R.string.role_inherit) else name,
                raw ?: (scheme[role].toArgb() and 0xffffff),
                { editing = (if (night) "d" else "l") + role.name },
                { change(d.paint(night, role, null)) })
        }
    }
    editing?.let { key ->
        val role = if (key == "seed") null else PaintRole.valueOf(key.drop(1))
        val dark = key.startsWith("d")
        val color = if (role == null) d[SEED] else d.palette(dark, wallpaper)[role].toArgb() and 0xffffff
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
            if (rgb == null) Text(stringResource(R.string.invalid_hex), color = classic.error)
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
