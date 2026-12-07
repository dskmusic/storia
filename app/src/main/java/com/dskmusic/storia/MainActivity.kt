package com.dskmusic.storia

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.dskmusic.storia.ui.CharEditScreen
import com.dskmusic.storia.ui.PerfScreen
import com.dskmusic.storia.ui.ClearFocusOnStop
import com.dskmusic.storia.ui.clearFocusOnTap
import com.dskmusic.storia.ui.CharactersScreen
import com.dskmusic.storia.ui.ChatScreen
import com.dskmusic.storia.ui.ChatsScreen
import com.dskmusic.storia.ui.GalleryScreen
import com.dskmusic.storia.ui.HelpScreen
import com.dskmusic.storia.ui.HomeScreen
import com.dskmusic.storia.ui.ModelsScreen
import com.dskmusic.storia.ui.ModelSearchScreen
import com.dskmusic.storia.ui.PlayScreen
import com.dskmusic.storia.ui.SettingsScreen
import com.dskmusic.storia.ui.StoriaTheme
import com.dskmusic.storia.ui.StoryNewScreen
import com.dskmusic.storia.ui.StoriesScreen
import com.dskmusic.storia.ui.TutorialScreen

sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data object Tutorial : Screen
    data object Help : Screen
    data object Models : Screen
    data object ModelSearch : Screen
    data object Chats : Screen
    data class Chat(val id: String) : Screen
    data object Characters : Screen
    data class CharEdit(val id: String?) : Screen
    data object Stories : Screen
    data object StoryNew : Screen
    data class Play(val id: String) : Screen
    data object Gallery : Screen
    data object Assistants : Screen
    data object Perf : Screen
}

class Nav(initial: Screen) {
    val stack = mutableStateListOf(initial)
    val current get() = stack.last()
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
}

class MainActivity : ComponentActivity() {
    /** Aplica el idioma elegido en Ajustes (automático = el del sistema). */
    override fun attachBaseContext(base: android.content.Context) {
        val lang = base.getSharedPreferences("storia", MODE_PRIVATE).getInt("lang", 0)
        if (lang == 0) {
            java.util.Locale.setDefault(android.content.res.Resources.getSystem().configuration.locales[0])
            super.attachBaseContext(base)
            return
        }
        val loc = java.util.Locale(if (lang == 1) "es" else "en")
        java.util.Locale.setDefault(loc)
        val cfg = android.content.res.Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // abrir la app desde el icono (no volver de recientes): memoria limpia
        if (savedInstanceState == null && intent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) Thread { com.dskmusic.storia.llm.Resident.tryReleaseAll() }.start()
        enableEdgeToEdge()
        if (savedInstanceState == null) handleView(intent)
        setContent { StoriaTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.fillMaxSize().imePadding().clearFocusOnTap()) { ClearFocusOnStop(); Root(); com.dskmusic.storia.ui.BackupImportHost() } } } }
    }

    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); setIntent(intent); handleView(intent) }

    /** Abrir un archivo .storia desde otra app: queda pendiente de confirmar la importación. */
    private fun handleView(i: android.content.Intent?) {
        if (i?.action == android.content.Intent.ACTION_VIEW) i.data?.let { com.dskmusic.storia.ui.BackupState.pending = it }
    }

    override fun onStart() { super.onStart(); StoriaApp.visible = true }
    /** Cerrar la app (p. ej. quitarla de recientes): se libera la memoria si no hay un trabajo de IA en marcha. */
    override fun onDestroy() { super.onDestroy(); if (isFinishing) Thread { com.dskmusic.storia.llm.Resident.tryReleaseAll() }.start() }
    override fun onStop() { super.onStop(); StoriaApp.visible = false; com.dskmusic.storia.data.Locks.open.clear() }   // al salir de la app, lo protegido vuelve a pedir contraseña
}

@Composable
private fun Root() {
    val nav = remember { Nav(if (StoriaApp.prefs.tutorialDone) Screen.Home else Screen.Tutorial) }
    var exitDlg by remember { mutableStateOf(false) }
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity

    // Permiso de notificaciones (Android 13+): se explica y se pide en cada arranque mientras falte.
    val perm = android.Manifest.permission.POST_NOTIFICATIONS
    fun missing() = android.os.Build.VERSION.SDK_INT >= 33 && activity != null &&
        androidx.core.content.ContextCompat.checkSelfPermission(activity, perm) != android.content.pm.PackageManager.PERMISSION_GRANTED
    var notifDlg by remember { mutableStateOf(missing()) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    if (notifDlg && nav.current != Screen.Tutorial) {
        AlertDialog(
            onDismissRequest = { notifDlg = false },
            title = { Text(stringResource(R.string.notif_title)) },
            text = { Text(stringResource(R.string.notif_body)) },
            confirmButton = {
                Button({
                    notifDlg = false
                    val asked = StoriaApp.prefs.notifAsked
                    // Tras denegarlo, el sistema ya no muestra el diálogo: se lleva a los ajustes de la app.
                    if (asked && activity != null && !activity.shouldShowRequestPermissionRationale(perm)) {
                        activity.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.packageName))
                    } else { StoriaApp.prefs.notifAsked = true; launcher.launch(perm) }
                }) { Text(stringResource(R.string.notif_allow)) }
            },
            dismissButton = { TextButton({ notifDlg = false }) { Text(stringResource(R.string.notif_later)) } },
        )
    }
    if (exitDlg) {
        AlertDialog(
            onDismissRequest = { exitDlg = false },
            title = { Text(stringResource(R.string.exit_title)) },
            text = { Text(stringResource(R.string.exit_body)) },
            confirmButton = { Button({ exitDlg = false; activity?.finish() }) { Text(stringResource(R.string.exit_btn)) } },
            dismissButton = { TextButton({ exitDlg = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    // Atrás deshace la navegación paso a paso; en la pantalla de inicio pide confirmación antes de salir.
    BackHandler(true) {
        when {
            nav.current == Screen.Tutorial -> { StoriaApp.prefs.tutorialDone = true; if (nav.stack.size > 1) nav.pop() else nav.replace(Screen.Home) }
            nav.stack.size > 1 -> nav.pop()
            else -> exitDlg = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        when (val s = nav.current) {
            Screen.Home -> HomeScreen(nav)
            Screen.Settings -> SettingsScreen(nav)
            Screen.Help -> HelpScreen(nav)
            Screen.Models -> ModelsScreen(nav)
            Screen.ModelSearch -> ModelSearchScreen(nav)
            Screen.Chats -> ChatsScreen(nav)
            is Screen.Chat -> ChatScreen(s.id, nav)
            Screen.Characters -> CharactersScreen(nav)
            is Screen.CharEdit -> CharEditScreen(s.id, nav)
            Screen.Stories -> StoriesScreen(nav)
            Screen.StoryNew -> StoryNewScreen(nav)
            is Screen.Play -> PlayScreen(s.id, nav)
            Screen.Gallery -> GalleryScreen(nav)
            Screen.Assistants -> ChatsScreen(nav, assistant = true)
            Screen.Perf -> PerfScreen(nav)
            Screen.Tutorial -> TutorialScreen(onDone = {
                StoriaApp.prefs.tutorialDone = true
                if (nav.stack.size > 1) nav.pop() else nav.replace(Screen.Home)
            })
        }
    }
}
