package com.dskmusic.storia.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.data.Story
import com.dskmusic.storia.llm.AiException
import com.dskmusic.storia.llm.Engine
import kotlinx.coroutines.launch

/** Diario del jugador: lugares y pistas de la historia hasta ahora. Se genera al abrirlo si hay turnos nuevos desde la última vez. */
@Composable
fun DiaryDialog(story: Story, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    fun refresh() {
        working = true; error = null
        scope.launch {
            try { StoriaApp.store.save(Engine.diary(ctx, StoriaApp.store.story(story.id) ?: story), keepDate = true) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: AiException) { error = e.res }
            catch (e: Throwable) { android.util.Log.e("Storia", "diary failed", e); error = R.string.err_ai }
            finally { working = false }
        }
    }
    LaunchedEffect(Unit) { if (story.diaryAt != story.turns.size && story.turns.isNotEmpty() && !working) refresh() }
    val s = StoriaApp.store.story(story.id) ?: story
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.diary_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (working) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text(stringResource(R.string.diary_working)); LiveTimer()
                }
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                if (s.diaryAt >= 0 || s.diaryPlaces.isNotEmpty() || s.diaryClues.isNotEmpty()) {
                    Text(stringResource(R.string.diary_places), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    if (s.diaryPlaces.isEmpty()) Text(stringResource(R.string.diary_none)) else s.diaryPlaces.forEach { Text("• $it") }
                    Text(stringResource(R.string.diary_clues), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                    if (s.diaryClues.isEmpty()) Text(stringResource(R.string.diary_none)) else s.diaryClues.forEach { Text("• $it") }
                } else if (!working && error == null) Text(stringResource(R.string.diary_empty))
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
        dismissButton = { TextButton({ refresh() }, enabled = !working && story.turns.isNotEmpty()) { Text(stringResource(R.string.diary_refresh)) } },
    )
}
