package com.dskmusic.storia.settings

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf

/** Ajustes de la app (SharedPreferences) con estado de Compose para que la UI reaccione. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("storia", Context.MODE_PRIVATE)

    private val _lang = mutableIntStateOf(sp.getInt("lang", 0))             // 0 automático (idioma del sistema), 1 español, 2 inglés
    private val _theme = mutableIntStateOf(sp.getInt("theme", 0))            // 0 auto, 1 claro, 2 oscuro, 3 OLED
    private val _accent = mutableIntStateOf(sp.getInt("accent", 0xFF00B0FF.toInt()))
    private val _tutorial = mutableStateOf(sp.getBoolean("tutorialDone", false))
    private val _wifiOnly = mutableStateOf(sp.getBoolean("wifiOnly", true))
    private val _hintScroll = mutableStateOf(sp.getBoolean("hintScroll", true))
    private val _accel = mutableStateOf(sp.getBoolean("accel2", false))
    private val _exportFormat = mutableIntStateOf(sp.getInt("exportFormat", 0))   // 0 PNG, 1 JPEG, 2 WebP
    private val _exportQuality = mutableIntStateOf(sp.getInt("exportQuality", 92))
    private val _recents = mutableStateOf(sp.getString("recents", "")!!.split(',').mapNotNull { it.toLongOrNull()?.toInt() })
    // Modelo elegido por función (se recuerda entre sesiones): group → id.
    private val models = mutableStateMapOf<String, String>().apply {
        sp.all.forEach { (k, v) -> if (k.startsWith("model_") && v is String) put(k.removePrefix("model_"), v) }
    }

    var lang: Int get() = _lang.intValue; set(v) { _lang.intValue = v; sp.edit().putInt("lang", v).apply() }
    var theme: Int get() = _theme.intValue; set(v) { _theme.intValue = v; sp.edit().putInt("theme", v).apply() }
    var accent: Int get() = _accent.intValue; set(v) { _accent.intValue = v; sp.edit().putInt("accent", v).apply() }
    var tutorialDone: Boolean get() = _tutorial.value; set(v) { _tutorial.value = v; sp.edit().putBoolean("tutorialDone", v).apply() }
    /** Descargar modelos solo con Wi-Fi (en datos móviles se pregunta antes). */
    var wifiOnly: Boolean get() = _wifiOnly.value; set(v) { _wifiOnly.value = v; sp.edit().putBoolean("wifiOnly", v).apply() }
    /** Aceleración XNNPACK (experimental): en algunos móviles aborta el proceso al crear la sesión, por eso va desactivada. */
    var accel: Boolean get() = _accel.value; set(v) { _accel.value = v; sp.edit().putBoolean("accel2", v).apply() }
    var exportFormat: Int get() = _exportFormat.intValue; set(v) { _exportFormat.intValue = v; sp.edit().putInt("exportFormat", v).apply() }
    var exportQuality: Int get() = _exportQuality.intValue; set(v) { _exportQuality.intValue = v; sp.edit().putInt("exportQuality", v).apply() }
    /** Pequeño rebote al abrir una pantalla con scroll, para indicar que hay más. */
    var hintScroll: Boolean get() = _hintScroll.value; set(v) { _hintScroll.value = v; sp.edit().putBoolean("hintScroll", v).apply() }
    val recents: List<Int> get() = _recents.value

    fun addRecent(c: Int) {
        val l = (listOf(c) + _recents.value.filter { it != c }).take(12)
        _recents.value = l
        sp.edit().putString("recents", l.joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() }).apply()
    }

    private val _notifyDone = mutableStateOf(sp.getBoolean("notifyDone", true))
    var notifyDone: Boolean get() = _notifyDone.value; set(v) { _notifyDone.value = v; sp.edit().putBoolean("notifyDone", v).apply() }
    var notifAsked: Boolean get() = sp.getBoolean("notifAsked", false); set(v) { sp.edit().putBoolean("notifAsked", v).apply() }

    private val _contentFilter = mutableStateOf(sp.getBoolean("contentFilter", true))
    /** Filtro de prompts sexuales (el de menores no se puede desactivar). */
    var contentFilter: Boolean get() = _contentFilter.value; set(v) { _contentFilter.value = v; sp.edit().putBoolean("contentFilter", v).apply() }
    private val _showFiltered = mutableStateOf(sp.getBoolean("showFiltered", true))
    /** Ofrecer también los modelos con filtros de seguridad (no abliterados) en la lista de modelos. */
    var showFiltered: Boolean get() = _showFiltered.value; set(v) { _showFiltered.value = v; sp.edit().putBoolean("showFiltered", v).apply() }
    private val _modelsCompact = mutableStateOf(sp.getBoolean("modelsCompact", false))
    var modelsCompact: Boolean get() = _modelsCompact.value; set(v) { _modelsCompact.value = v; sp.edit().putBoolean("modelsCompact", v).apply() }
    var reportedPrompts: Set<String> get() = sp.getStringSet("reported", emptySet()) ?: emptySet(); set(v) { sp.edit().putStringSet("reported", v).apply() }

    private val _fixFaces = mutableStateOf(sp.getBoolean("fixFaces", false))
    /** Restaura con GFPGAN las caras de las imágenes generadas (si el paquete de caras está instalado). */
    var fixFaces: Boolean get() = _fixFaces.value; set(v) { _fixFaces.value = v; sp.edit().putBoolean("fixFaces", v).apply() }
    private val _fullDec = mutableStateOf(sp.getBoolean("fullDecoder", false))
    /** VAE completo de Stable Diffusion en vez de TAESD: más detalle, más lento y más memoria. */
    var fullDecoder: Boolean get() = _fullDec.value; set(v) { _fullDec.value = v; sp.edit().putBoolean("fullDecoder", v).apply() }
    private val _xnnSplit = mutableStateOf(sp.getBoolean("xnnSplit", true))
    var xnnSplit: Boolean get() = _xnnSplit.value; set(v) { _xnnSplit.value = v; sp.edit().putBoolean("xnnSplit", v).apply() }
    /** Pasos de difusión (solo modelos de varios pasos; SDXS usa 1). */
    val genSteps: Int get() = 1

    /** Modo contenido adulto = filtro de contenido sexual desactivado. Con él, el cambio de cara con caras guardadas se desactiva (política de Google Play). */
    val adult: Boolean get() = !contentFilter
    private val _threads = mutableStateOf(sp.getInt("threadMode", 0))
    /** Hilos del modelo: 0 = 6 y 6 (por defecto), 1 = 6 al escribir y 8 al leer, 2 = 4 y 4. */
    var threadMode: Int get() = _threads.value; set(v) { _threads.value = v; sp.edit().putInt("threadMode", v).apply() }
    private val _perf = mutableStateOf(sp.getBoolean("perfMode", true))
    /** Modo rendimiento: pistas de CPU y prioridad de hilos mientras la IA trabaja. */
    var perfMode: Boolean get() = _perf.value; set(v) { _perf.value = v; sp.edit().putBoolean("perfMode", v).apply() }
    private val _keep = mutableStateOf(sp.getBoolean("keepModels", false))
    /** Con 10 GB o más de RAM: no descargar los modelos de memoria al cambiar de tarea. */
    var keepModels: Boolean get() = _keep.value; set(v) { _keep.value = v; sp.edit().putBoolean("keepModels", v).apply() }
    private val _autoImg = mutableStateOf(sp.getBoolean("autoImages", false))
    /** Ilustrar cada turno de las historias automáticamente (segundo plano). */
    var autoImages: Boolean get() = _autoImg.value; set(v) { _autoImg.value = v; sp.edit().putBoolean("autoImages", v).apply() }
    private val _contentLang = mutableIntStateOf(sp.getInt("contentLang", 0))
    /** Idioma del contenido (chat, historias, voz): 0 como la interfaz, 1 español, 2 inglés. */
    var contentLang: Int get() = _contentLang.intValue; set(v) { _contentLang.intValue = v; sp.edit().putInt("contentLang", v).apply() }
    private val _style = mutableStateOf(sp.getString("imgStyle", "") ?: "")
    /** Prefijo de estilo para todas las imágenes (en inglés), p. ej. "digital painting, cinematic". */
    var imgStyle: String get() = _style.value; set(v) { _style.value = v; sp.edit().putString("imgStyle", v).apply() }
    private val _temp = mutableIntStateOf(sp.getInt("temp", 75))
    /** Creatividad del LLM ×100 (0,75 por defecto). */
    var temp: Int get() = _temp.intValue; set(v) { _temp.intValue = v; sp.edit().putInt("temp", v).apply() }
    private val _speed = mutableIntStateOf(sp.getInt("ttsSpeed", 100))
    /** Velocidad de la voz ×100. */
    var ttsSpeed: Int get() = _speed.intValue; set(v) { _speed.intValue = v; sp.edit().putInt("ttsSpeed", v).apply() }

    /** Id del modelo elegido para [group] ("" = el de por defecto). */
    fun model(group: String): String = models[group] ?: ""
    fun setModel(group: String, id: String) { models[group] = id; sp.edit().putString("model_$group", id).apply() }
}
