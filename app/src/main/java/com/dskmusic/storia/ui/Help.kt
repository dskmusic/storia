package com.dskmusic.storia.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.Screen

private val topics = listOf(
    R.string.help_chars_t to R.string.help_chars_b,
    R.string.help_chat_t to R.string.help_chat_b,
    R.string.help_voice_t to R.string.help_voice_b,
    R.string.help_stories_t to R.string.help_stories_b,
    R.string.help_images_t to R.string.help_images_b,
    R.string.help_viewer_t to R.string.help_viewer_b,
    R.string.help_lists_t to R.string.help_lists_b,
    R.string.help_lock_t to R.string.help_lock_b,
    R.string.help_export_t to R.string.help_export_b,
    R.string.help_models_t to R.string.help_models_b,
    R.string.help_content_t to R.string.help_content_b,
    R.string.help_tips_t to R.string.help_tips_b,
    R.string.help_privacy_t to R.string.help_privacy_b,
)

@Composable
fun HelpScreen(nav: Nav) {
    Scaffold(topBar = { TopAppBar(title = { AppTitle(26.sp, showBy = false) }, navigationIcon = { BackButton { nav.pop() } }) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.help_intro), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            topics.forEachIndexed { i, (t, b) -> HelpCard(stringResource(t), stringResource(b), startOpen = i == 0) }
            Button({ nav.push(Screen.Tutorial) }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.replay_tutorial)) }
            Text(stringResource(R.string.help_footer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 32.dp))
        }
    }
}

@Composable
private fun HelpCard(title: String, body: String, startOpen: Boolean) {
    var open by remember { mutableStateOf(startOpen) }
    Card(
        Modifier.fillMaxWidth().animateContentSize().clickable { open = !open },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
            if (open) Text(body, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
