package com.dskmusic.storia

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.app.Application
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ClipTokenizer
import com.dskmusic.storia.ai.FaceStore
import com.dskmusic.storia.ai.Ort
import com.dskmusic.storia.ai.PromptFilter
import com.dskmusic.storia.data.Store
import com.dskmusic.storia.llm.Resident
import com.dskmusic.storia.models.ModelManager
import com.dskmusic.storia.settings.Prefs

class StoriaApp : Application() {
    companion object {
        lateinit var prefs: Prefs
        lateinit var models: ModelManager
        lateinit var faces: FaceStore
        lateinit var store: Store
        private lateinit var app: StoriaApp
        fun appContext(): android.content.Context = app
        /** Tokenizador CLIP: se carga la primera vez que se usa (parsea 1 MB de vocabulario). */
        val tokenizer: ClipTokenizer by lazy { ClipTokenizer(app) }
        /** La actividad está en pantalla (para avisar solo si el usuario está en otra app). */
        @Volatile var visible = false
        /** Ámbito de la app: trabajos largos (crear mundo/personaje) que no deben morir al salir de una pantalla. */
        val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
        /** Sube cada vez que se sobrescribe una imagen en disco: las miniaturas en memoria se recargan. */
        var imageStamp by androidx.compose.runtime.mutableIntStateOf(0)
    }

    override fun onCreate() {
        super.onCreate()
        app = this
        prefs = Prefs(this)
        models = ModelManager(this, Catalog.load(this), prefs)
        faces = FaceStore(this)
        store = Store(this)
        com.dskmusic.storia.llm.Telemetry.init(this)
        PromptFilter.reported = prefs.reportedPrompts
        PromptFilter.enabled = prefs.contentFilter
    }

    /** Libera los modelos cargados si el sistema necesita memoria. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // ponytail: si hay una inferencia en curso no se cierra la sesión (crash nativo al volver de otra app).
        if (level >= TRIM_MEMORY_RUNNING_LOW && !Ort.busy && !Ort.pinned && !com.dskmusic.storia.llm.Resident.lock.isLocked) Resident.releaseAll()
    }
}
