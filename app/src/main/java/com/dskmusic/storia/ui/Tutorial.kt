package com.dskmusic.storia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import kotlinx.coroutines.launch

@Composable
fun TutorialScreen(onDone: () -> Unit) {
    val pages = listOf(
        Triple(Icons.Default.Groups, R.string.tut1_t, R.string.tut1_b),
        Triple(Icons.Default.ChatBubble, R.string.tut2_t, R.string.tut2_b),
        Triple(Icons.Default.AutoStories, R.string.tut3_t, R.string.tut3_b),
        Triple(Icons.Default.VolumeUp, R.string.tut4_t, R.string.tut4_b),
        Triple(Icons.Default.CloudDownload, R.string.tut5_t, R.string.tut5_b),
        Triple(Icons.Default.Memory, R.string.tut7_t, R.string.tut7_b),
        Triple(Icons.Default.Shield, R.string.tut8_t, R.string.tut8_b),
        Triple(Icons.Default.Lock, R.string.tut6_t, R.string.tut6_b),
    )
    val state = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onDone) { Text(stringResource(R.string.skip)) }
        }
        HorizontalPager(state, Modifier.weight(1f)) { i ->
            val (icon, t, b) = pages[i]
            Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(120.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Text(stringResource(t), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 28.dp))
                Text(stringResource(b), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) { i ->
                Box(
                    Modifier.padding(4.dp).size(if (i == state.currentPage) 12.dp else 8.dp).clip(CircleShape)
                        .background(if (i == state.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                )
            }
        }
        Button(
            onClick = { if (state.currentPage == pages.lastIndex) onDone() else scope.launch { state.animateScrollToPage(state.currentPage + 1) } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        ) { Text(stringResource(if (state.currentPage == pages.lastIndex) R.string.start else R.string.next)) }
    }
}
