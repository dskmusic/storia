package com.dskmusic.storia.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.llm.Resident

/** Descripción corta del modelo de texto [id] (recurso `model_desc_<id>`), o null si no tiene. */
@Composable
fun modelDesc(id: String): String? {
    val ctx = LocalContext.current
    val res = ctx.resources.getIdentifier("model_desc_" + id.replace('-', '_'), "string", ctx.packageName)
    return if (res != 0) stringResource(res) else null
}

/** Selector del modelo de texto con descripción, para los generadores. Solo ofrece los ya descargados. */
@Composable
fun ModelPicker(card: Boolean = true) {
    val mm = StoriaApp.models
    val ready = mm.variants(Catalog.LLM).filter { mm.isReady(it.id) }
    if (ready.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val cur = mm.selected(Catalog.LLM)
    val body: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(cur?.name.orEmpty(), style = MaterialTheme.typography.titleSmall)
                    cur?.let { modelDesc(it.id) }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (ready.size > 1) Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
            if (open) ready.forEach { d ->
                Row(Modifier.fillMaxWidth().clickable { pick(d.id); open = false }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(cur?.id == d.id, { pick(d.id); open = false })
                    Column {
                        Text(d.name, style = MaterialTheme.typography.bodyMedium)
                        modelDesc(d.id)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
    if (card) SectionCard(R.string.sec_model, Icons.Default.Psychology) { body() } else body()
}

private fun pick(id: String) {
    if (StoriaApp.models.selected(Catalog.LLM)?.id == id) return
    StoriaApp.prefs.setModel(Catalog.LLM, id)
    Resident.tryReleaseAll()
}
