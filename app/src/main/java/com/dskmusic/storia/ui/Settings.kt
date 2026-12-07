package com.dskmusic.storia.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dskmusic.storia.BuildConfig
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.Screen
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.PromptFilter

private val accents = listOf(0xFFB388FF, 0xFF00B0FF, 0xFF00E676, 0xFFFFC400, 0xFFFF5252, 0xFFFF4081, 0xFFFF6E40).map { it.toInt() }

@Composable
fun Modifier.horizontalScrollCompat() = this.then(Modifier.horizontalScroll(rememberScrollState()))

@Composable
fun SettingsScreen(nav: Nav) {
    val p = StoriaApp.prefs
    val ctx = LocalContext.current
    var accentDialog by remember { mutableStateOf(false) }
    var adultDlg by remember { mutableStateOf(false) }
    var regDlg by remember { mutableStateOf(false) }
    Scaffold(topBar = { StoriaTopBar(nav) }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).hintedScroll(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Section(R.string.language)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(stringResource(R.string.lang_auto), "Español", "English").forEachIndexed { i, label ->
                    FilterChip(p.lang == i, { if (p.lang != i) { p.lang = i; (ctx as? android.app.Activity)?.recreate() } }, { Text(label) })
                }
            }
            Text(stringResource(R.string.content_lang), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(stringResource(R.string.content_lang_ui), "Español", "English").forEachIndexed { i, label -> FilterChip(p.contentLang == i, { p.contentLang = i }, { Text(label) }) }
            }
            Text(stringResource(R.string.content_lang_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Section(R.string.theme)
            val themes = listOf(R.string.theme_auto, R.string.theme_light, R.string.theme_dark, R.string.theme_oled)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                themes.forEachIndexed { i, r -> FilterChip(p.theme == i, { p.theme = i }, { Text(stringResource(r)) }) }
            }
            Section(R.string.accent)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                accents.forEach { c -> ColorSwatch(c) { p.accent = c } }
                OutlinedButton({ accentDialog = true }) { Text(stringResource(R.string.custom)) }
            }
            HorizontalDivider()
            Section(R.string.set_text_ai)
            LabeledSlider(stringResource(R.string.temp), p.temp.toFloat(), 20f..120f, "%.2f".format(p.temp / 100f)) { p.temp = it.toInt() }
            Text(stringResource(R.string.temp_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LabeledSlider(stringResource(R.string.tts_speed), p.ttsSpeed.toFloat(), 70f..140f, "%.2f×".format(p.ttsSpeed / 100f)) { p.ttsSpeed = it.toInt() }
            OutlinedButton({ regDlg = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.clear_registry)) }
            Text(stringResource(R.string.clear_registry_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Section(R.string.set_images)
            SwitchRow(R.string.auto_images, R.string.auto_images_hint, p.autoImages) { p.autoImages = it }
            OutlinedTextField(
                p.imgStyle, { p.imgStyle = it.take(120) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.img_style)) }, supportingText = { Text(stringResource(R.string.img_style_hint)) },
            )
            SwitchRow(R.string.fix_faces, R.string.fix_faces_hint, p.fixFaces) { p.fixFaces = it }
            SwitchRow(R.string.full_decoder, R.string.full_decoder_hint, p.fullDecoder) { p.fullDecoder = it; com.dskmusic.storia.ai.Diffusion.release() }
            HorizontalDivider()
            Section(R.string.ai_models)
            OutlinedButton({ nav.push(Screen.Models) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.manage_models)) }
            SwitchRow(R.string.wifi_only, R.string.wifi_only_hint, p.wifiOnly) { p.wifiOnly = it }
            SwitchRow(R.string.keep_models, R.string.keep_models_hint, p.keepModels) { p.keepModels = it }
            SwitchRow(R.string.perf_mode, R.string.perf_mode_hint, p.perfMode) { p.perfMode = it }
            Text(stringResource(R.string.threads_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(R.string.threads_0, R.string.threads_1, R.string.threads_2).forEachIndexed { i, r ->
                    SegmentedButton(p.threadMode == i, { p.threadMode = i }, SegmentedButtonDefaults.itemShape(i, 3), label = { Text(stringResource(r), maxLines = 1) })
                }
            }
            Text(stringResource(listOf(R.string.threads_0_hint, R.string.threads_1_hint, R.string.threads_2_hint)[p.threadMode]), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow(R.string.accel, R.string.accel_hint, p.accel) { p.accel = it; com.dskmusic.storia.ai.Ort.releaseAll() }
            HorizontalDivider()
            Section(R.string.content_section)
            SwitchRow(R.string.adult_mode, R.string.adult_mode_hint, !p.contentFilter) { on -> if (on) adultDlg = true else { p.contentFilter = true; PromptFilter.enabled = true } }
            Text(stringResource(R.string.minors_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow(R.string.show_filtered, R.string.show_filtered_hint, p.showFiltered) { p.showFiltered = it }
            HorizontalDivider()
            Section(R.string.set_app)
            SwitchRow(R.string.hint_scroll, R.string.hint_scroll_hint, p.hintScroll) { p.hintScroll = it }
            SwitchRow(R.string.notify_done, R.string.notify_done_hint, p.notifyDone) { p.notifyDone = it }
            Section(R.string.export)
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("PNG", "JPEG", "WebP").forEachIndexed { i, label -> FilterChip(p.exportFormat == i, { p.exportFormat = i }, { Text(label) }) }
            }
            if (p.exportFormat != 0) LabeledSlider(stringResource(R.string.quality), p.exportQuality.toFloat(), 50f..100f, "${p.exportQuality} %") { p.exportQuality = it.toInt() }
            Text(stringResource(R.string.export_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Section(R.string.backup_title)
            BackupSection()
            HorizontalDivider()
            OutlinedButton({
                val text = com.dskmusic.storia.llm.Report.build(ctx)
                (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Storia", text))
                android.widget.Toast.makeText(ctx, ctx.getString(R.string.report_copied), android.widget.Toast.LENGTH_SHORT).show()
            }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.report_btn)) }
            OutlinedButton({ nav.push(Screen.Perf) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.perf_title)) }
            Text(stringResource(R.string.report_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton({ nav.push(Screen.Tutorial) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.replay_tutorial)) }
            OutlinedButton({ nav.push(Screen.Help) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.help)) }
            HorizontalDivider()
            Section(R.string.about)
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val link = MaterialTheme.colorScheme.primary
                AppLogo(88.dp)
                AppTitle(34.sp, animate = false)
                Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Text(stringResource(R.string.licenses_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Text(stringResource(R.string.ai_use_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({
                        try { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$DSK_MAIL")), DSK_MAIL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { android.widget.Toast.makeText(ctx, DSK_MAIL, android.widget.Toast.LENGTH_LONG).show() }
                    }) { Icon(Icons.Default.Email, DSK_MAIL, tint = link) }
                    IconButton({ try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DSK_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { } }) { Icon(Icons.Default.Language, "DSK", tint = link) }
                }
                AttributionFooter()
            }
            Box(Modifier.height(24.dp))
        }
    }
    if (regDlg) AlertDialog(
        onDismissRequest = { regDlg = false },
        title = { Text(stringResource(R.string.clear_registry)) },
        text = { Text(stringResource(R.string.clear_registry_body)) },
        confirmButton = { Button({ regDlg = false; com.dskmusic.storia.llm.Registry.clear(ctx) }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ regDlg = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (adultDlg) AlertDialog(
        onDismissRequest = { adultDlg = false },
        title = { Text(stringResource(R.string.adult_title)) },
        text = { Text(stringResource(R.string.adult_body)) },
        confirmButton = { Button({ adultDlg = false; p.contentFilter = false; PromptFilter.enabled = false }) { Text(stringResource(R.string.adult_ok)) } },
        dismissButton = { TextButton({ adultDlg = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (accentDialog) ColorPickerDialog(p.accent, { accentDialog = false }) { p.accent = it; accentDialog = false }
}
