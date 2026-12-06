package com.dskmusic.storia.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.R

const val DSK_URL = "https://www.dskmusic.com/dsk_dev_redirect.php"
const val DSK_MAIL = "dskmusicapps@gmail.com"

@Composable
fun BackButton(onClick: () -> Unit) {
    IconButton(onClick) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
}

@Composable
fun Section(r: Int) = Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(width = 4.dp, height = 18.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
    Text(stringResource(r), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 8.dp))
}

@Composable
fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, valueText: String, onDone: (() -> Unit)? = null, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range, onValueChangeFinished = onDone)
    }
}

@Composable
fun SwitchRow(label: Int, hint: Int?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Switch(checked, onChange)
        }
        if (hint != null) Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Muestra de color; al tocarla abre el selector. */
@Composable
fun ColorSwatch(color: Int, size: Int = 36, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Color(color))
            .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable(onClick = onClick),
    )
}

@Composable
fun ColorPickerDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val hsv = remember { val a = FloatArray(3); android.graphics.Color.colorToHSV(initial, a); a }
    var h by remember { mutableFloatStateOf(hsv[0]) }
    var s by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    val cur = Color.hsv(h, s, v)
    var hex by remember { mutableStateOf(String.format("%06X", initial and 0xFFFFFF)) }
    fun syncHex() { hex = String.format("%06X", cur.toArgb() and 0xFFFFFF) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pick_color)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Canvas(
                    Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(8.dp))
                        .pointerInput(Unit) { detectTapGestures { o -> s = (o.x / size.width).coerceIn(0f, 1f); v = 1f - (o.y / size.height).coerceIn(0f, 1f); syncHex() } }
                        .pointerInput(Unit) { detectDragGestures { c, _ -> s = (c.position.x / size.width).coerceIn(0f, 1f); v = 1f - (c.position.y / size.height).coerceIn(0f, 1f); syncHex() } },
                ) {
                    drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(h, 1f, 1f))))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val c = Offset(s * size.width, (1f - v) * size.height)
                    drawCircle(Color.White, 10.dp.toPx(), c, style = Stroke(3.dp.toPx()))
                    drawCircle(Color.Black, 12.dp.toPx(), c, style = Stroke(1.dp.toPx()))
                }
                Box(Modifier.fillMaxWidth().height(32.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 10.dp).clip(RoundedCornerShape(16.dp))) {
                        drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f, 1f, 1f) }), size = Size(size.width, size.height))
                    }
                    Slider(
                        value = h, onValueChange = { h = it; syncHex() }, valueRange = 0f..359.9f,
                        colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(cur).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
                    OutlinedTextField(
                        value = hex, singleLine = true, label = { Text("HEX") },
                        onValueChange = { t ->
                            val c = t.trim().removePrefix("#").uppercase().take(6)
                            hex = c
                            if (c.length == 6 && c.all { it in "0123456789ABCDEF" }) {
                                val a = FloatArray(3)
                                android.graphics.Color.colorToHSV(0xFF000000.toInt() or c.toInt(16), a)
                                h = a[0]; s = a[1]; v = a[2]
                            }
                        },
                    )
                }
                val recents = StoriaApp.prefs.recents
                if (recents.isNotEmpty()) {
                    Text(stringResource(R.string.recent), style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(recents) { c ->
                            ColorSwatch(c, 32) {
                                val a = FloatArray(3); android.graphics.Color.colorToHSV(c, a)
                                h = a[0]; s = a[1]; v = a[2]; hex = String.format("%06X", c and 0xFFFFFF)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { val c = cur.toArgb(); StoriaApp.prefs.addRecent(c); onPick(c) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Muestra de color con su diálogo incorporado. */
@Composable
fun ColorField(label: String, color: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        ColorSwatch(color) { open = true }
    }
    if (open) ColorPickerDialog(color, { open = false }) { onChange(it); open = false }
}

/** Logo de la app (el icono) con esquinas redondeadas. */
@Composable
fun AppLogo(size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Color(0xFF0B0F1A))) {
        Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.size(size))
    }
}

/** "Storia" grande + "by DSK" pequeño, con un degradado que fluye por las letras. */
@Composable
fun AppTitle(fontSize: TextUnit, modifier: Modifier = Modifier, animate: Boolean = true, showBy: Boolean = true) {
    val shift = if (animate) {
        val t = rememberInfiniteTransition(label = "title")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(4500, easing = LinearEasing)), label = "shift").value
    } else 0.3f
    val span = with(LocalDensity.current) { fontSize.toPx() * 7f }
    val colors = listOf(Color(0xFF00E5FF), Color(0xFF7C4DFF), Color(0xFFFF4081), Color(0xFFFFAB40), Color(0xFF00E5FF))
    val brush = Brush.linearGradient(colors, Offset(shift * span, 0f), Offset(shift * span + span, 0f), TileMode.Repeated)
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(
            "Storia",
            style = TextStyle(brush = brush, fontSize = fontSize, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, fontFamily = FontFamily.SansSerif, letterSpacing = 0.5.sp),
        )
        if (showBy) Text(
            "by DSK", Modifier.padding(start = 6.dp, bottom = (fontSize.value * 0.12f).dp),
            style = TextStyle(brush = brush, fontSize = fontSize * 0.42f, fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic, fontFamily = FontFamily.SansSerif),
        )
    }
}

/** "Made with ❤️ by DSK" con el enlace a la web. */
@Composable
fun AttributionFooter(modifier: Modifier = Modifier) {
    val link = MaterialTheme.colorScheme.primary
    val made = stringResource(R.string.made_with)
    Text(
        buildAnnotatedString {
            append(made); append(" ")
            withLink(LinkAnnotation.Url(DSK_URL, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline)))) { append("DSK") }
        },
        modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
    )
}

/** Estado de scroll horizontal que, una vez por imagen, se desplaza un poco a la izquierda y vuelve (si el ajuste está activo). */
@Composable
fun rememberHintedRowScroll(shown: () -> Boolean, markShown: () -> Unit): androidx.compose.foundation.ScrollState {
    val st = rememberScrollState()
    LaunchedEffect(Unit) {
        if (!StoriaApp.prefs.hintScroll || shown()) return@LaunchedEffect
        kotlinx.coroutines.delay(900)
        if (st.maxValue > 40) {
            markShown()
            st.animateScrollTo(minOf(st.maxValue, 150), tween(380))
            st.animateScrollTo(0, tween(420))
        }
    }
    return st
}

/** Scroll vertical con un pequeño "rebote" al entrar para que el usuario sepa que hay más contenido. */
fun Modifier.hintedScroll(state: androidx.compose.foundation.ScrollState? = null): Modifier = this.composed {
    val st = state ?: rememberScrollState()
    LaunchedEffect(Unit) {
        if (!StoriaApp.prefs.hintScroll) return@LaunchedEffect
        kotlinx.coroutines.delay(700)
        if (st.maxValue > 40) {
            val d = (st.maxValue / 2).coerceIn(40, 120)
            st.animateScrollTo(d, tween(320))
            st.animateScrollTo(0, tween(380))
        }
    }
    this.verticalScroll(st)
}
