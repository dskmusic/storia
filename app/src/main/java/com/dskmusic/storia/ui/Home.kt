package com.dskmusic.storia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.Screen
import com.dskmusic.storia.llm.Creator

/**
 * Tarjeta de inicio: fondo con degradado del color de la sección, borde con brillo, icono grande de marca de agua,
 * "baldosa" de icono con degradado y flecha. [wide] = a todo el ancho; si no, vertical para la rejilla 2×2.
 */
@Composable
private fun HomeCard(icon: ImageVector, title: Int, body: Int, accent: Color, accent2: Color, modifier: Modifier = Modifier, wide: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(26.dp)
    val tile = Brush.linearGradient(listOf(accent, accent2))
    Box(
        modifier.clip(shape)
            .background(cs.surfaceVariant.copy(alpha = 0.45f))
            .background(Brush.linearGradient(listOf(accent.copy(alpha = if (wide) 0.34f else 0.20f), accent2.copy(alpha = if (wide) 0.16f else 0.06f))))
            .border(1.dp, Brush.linearGradient(listOf(accent.copy(alpha = 0.70f), accent2.copy(alpha = 0.12f))), shape)
            .clickable(onClick = onClick),
    ) {
        // marca de agua: el mismo icono, enorme y casi transparente, asomando por la esquina
        Icon(icon, null, Modifier.align(Alignment.BottomEnd).offset(x = 28.dp, y = 28.dp).size(if (wide) 130.dp else 110.dp), tint = accent.copy(alpha = 0.10f))
        if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(62.dp).clip(RoundedCornerShape(20.dp)).background(tile), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(34.dp), tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(body), Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface.copy(alpha = 0.72f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = accent, modifier = Modifier.size(22.dp))
        } else Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(50.dp).clip(RoundedCornerShape(16.dp)).background(tile), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(28.dp), tint = Color.White) }
                Spacer(Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(body), Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurface.copy(alpha = 0.72f), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun HomeScreen(nav: Nav) {
    // SIN scroll: las tarjetas se reparten el alto restante; iconos de arriba y pie van encima (Box).
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 72.dp, bottom = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AppLogo(56.dp)
            AppTitle(30.sp, Modifier.padding(top = 6.dp))
            Text(stringResource(R.string.tagline), Modifier.padding(top = 4.dp, bottom = 24.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                HomeCard(Icons.Default.AutoStories, R.string.home_stories, R.string.home_stories_hint, Color(0xFFFFB74D), Color(0xFFFF6E9C), Modifier.fillMaxWidth().weight(1f), wide = true) {
                    nav.push(Screen.Stories)
                    if (Creator.storyActive) nav.push(Screen.StoryNew)   // hay una historia creándose: vuelve a su consola
                }
                // cuadrícula 2×2: el chat es una tarjeta más, sin destacar
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    HomeCard(Icons.Default.Groups, R.string.home_chars, R.string.home_chars_hint, Color(0xFF69F0AE), Color(0xFF26C6DA), Modifier.weight(1f).fillMaxHeight()) { nav.push(Screen.Characters) }
                    HomeCard(Icons.Default.PhotoLibrary, R.string.home_gallery, R.string.home_gallery_hint, Color(0xFFFF8A65), Color(0xFFF06292), Modifier.weight(1f).fillMaxHeight()) { nav.push(Screen.Gallery) }
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    HomeCard(Icons.Default.ChatBubble, R.string.home_chat, R.string.home_chat_hint, Color(0xFF4FC3F7), Color(0xFFB388FF), Modifier.weight(1f).fillMaxHeight()) { nav.push(Screen.Chats) }
                    HomeCard(Icons.Default.SmartToy, R.string.home_assistant, R.string.home_assistant_hint, Color(0xFFB0BEC5), Color(0xFF7986CB), Modifier.weight(1f).fillMaxHeight()) { nav.push(Screen.Assistants) }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)) { AttributionFooter() }
        Row(Modifier.align(Alignment.TopEnd)) {
            IconButton({ nav.push(Screen.Models) }) { Icon(Icons.Default.CloudDownload, stringResource(R.string.ai_models)) }
            IconButton({ nav.push(Screen.Help) }) { Icon(Icons.AutoMirrored.Filled.HelpOutline, stringResource(R.string.help)) }
            IconButton({ nav.push(Screen.Settings) }) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
        }
    }
}
