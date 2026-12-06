package com.dskmusic.storia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ModelDef
import com.dskmusic.storia.llm.Resident

/** Descripción corta del modelo de texto [id] (recurso `model_desc_<id>`), o null si no tiene. */
@Composable
fun modelDesc(id: String): String? {
    val ctx = LocalContext.current
    val res = ctx.resources.getIdentifier("model_desc_" + id.replace('-', '_'), "string", ctx.packageName)
    return if (res != 0) stringResource(res) else null
}

@Composable
private fun Pill(icon: ImageVector, text: String, color: Color) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, null, Modifier.size(13.dp), tint = color)
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Etiquetas del modelo de texto: sin censura / oficial, velocidad, peso, parámetros, tipo e idiomas. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelBadges(def: ModelDef) {
    val cs = MaterialTheme.colorScheme
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (def.uncensored) Pill(Icons.Default.LockOpen, stringResource(R.string.badge_uncensored), cs.primary)
        else Pill(Icons.Default.Shield, stringResource(R.string.badge_official), cs.tertiary)
        Pill(Icons.Default.Speed, stringResource(when (def.speed) { 3 -> R.string.speed_3; 1 -> R.string.speed_1; else -> R.string.speed_2 }), cs.secondary)
        Pill(Icons.Default.Storage, sizeText(def.totalSize), cs.secondary)
        if (def.params.isNotBlank()) Pill(Icons.Default.Memory, def.params + " · " + stringResource(if (def.hybrid) R.string.badge_hybrid else R.string.badge_transformer), cs.secondary)
        Pill(Icons.Default.Translate, def.langs.joinToString("/") { it.uppercase() }, cs.secondary)
    }
}

/** Selector del modelo de texto, en tarjetas, para los generadores. Solo ofrece los ya descargados. */
@Composable
fun ModelPicker(card: Boolean = true) {
    val mm = StoriaApp.models
    val ready = mm.variants(Catalog.LLM).filter { mm.isReady(it.id) }
    if (ready.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val cur = mm.selected(Catalog.LLM)
    val pc = MaterialTheme.colorScheme.primary
    val body: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable(enabled = ready.size > 1) { open = !open }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(cur?.name.orEmpty(), style = MaterialTheme.typography.titleSmall)
                    cur?.let { ModelBadges(it) }
                    cur?.let { modelDesc(it.id) }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (ready.size > 1) Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
            if (open) ready.filter { it.id != cur?.id }.forEach { d ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, pc.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                        .clickable { pick(d.id); open = false }.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(d.name, style = MaterialTheme.typography.titleSmall)
                    ModelBadges(d)
                    modelDesc(d.id)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
