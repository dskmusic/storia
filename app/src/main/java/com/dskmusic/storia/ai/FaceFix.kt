package com.dskmusic.storia.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.dskmusic.storia.BusyService
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.llm.AiException
import com.dskmusic.storia.llm.Resident
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** "Mejorar caras" sobre una imagen ya generada (mismo modelo de restauración que al generar). */
object FaceFix {
    fun ready(): Boolean = FaceFiles.of(StoriaApp.models) != null

    /** La imagen con las caras restauradas, o null si no se detecta ninguna. Lanza [AiException] si falta el modelo. */
    suspend fun enhance(ctx: Context, f: File): Bitmap? {
        val app = ctx.applicationContext
        val files = FaceFiles.of(StoriaApp.models) ?: throw AiException(R.string.err_model_missing)
        return Resident.lock.withLock {
            Resident.prepare(app, Resident.Kind.FACE)
            Ort.pin()
            BusyService.start(app, R.string.busy_img)
            try {
                withContext(Dispatchers.Default) {
                    val bmp = BitmapFactory.decodeFile(f.path) ?: throw AiException(R.string.err_ai)
                    val faces = FaceSwap.detect(bmp, files)
                    if (faces.isEmpty()) null else FaceSwap.restore(bmp, files, faces, 1f)
                }
            } finally {
                Ort.unpin(); BusyService.stop(app)
                if (!(Resident.totalRamGb(app) >= 10f && StoriaApp.prefs.keepModels)) FaceSwap.release()
            }
        }
    }

    /** Sobrescribe la imagen en disco (JPEG 92, como al generarla) y avisa a toda la app para que la recargue. */
    fun overwrite(f: File, b: Bitmap) {
        val tmp = File(f.path + ".tmp")
        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
        StoriaApp.imageStamp++
    }
}
