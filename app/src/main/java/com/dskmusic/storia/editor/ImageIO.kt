package com.dskmusic.storia.editor

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

object ImageIO {
    /** Lado máximo de trabajo: más grande se reduce (límite de textura de la GPU y de memoria). */
    const val MAX_SIDE = 4096

    /** Decodifica con muestreo, respeta EXIF y deja un bitmap ARGB_8888 mutable de lado largo ≤ [MAX_SIDE]. Lanza si no se puede. */
    fun decode(ctx: Context, uri: Uri): Bitmap {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds); true } ?: false).also { if (!it) error("open") }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("bounds")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888; inMutable = true }
        var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: error("decode")
        val orientation: Int = (try {
            cr.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        } catch (_: Exception) { null }) ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
        }
        val longSide = max(bmp.width, bmp.height)
        if (longSide > MAX_SIDE) { val k = MAX_SIDE.toFloat() / longSide; m.postScale(k, k) }
        if (!m.isIdentity) {
            val t = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (t !== bmp) bmp.recycle()
            bmp = t
        }
        if (!bmp.isMutable || bmp.config != Bitmap.Config.ARGB_8888) {
            val t = bmp.copy(Bitmap.Config.ARGB_8888, true); bmp.recycle(); bmp = t
        }
        return bmp
    }

    @Suppress("DEPRECATION")
    private fun webp() = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

    private fun format(fmt: Int) = when (fmt) {
        1 -> Triple(Bitmap.CompressFormat.JPEG, "image/jpeg", "jpg")
        2 -> Triple(webp(), "image/webp", "webp")
        else -> Triple(Bitmap.CompressFormat.PNG, "image/png", "png")
    }

    /** JPEG no tiene transparencia: se aplana sobre blanco. */
    private fun flatten(b: Bitmap): Bitmap {
        val o = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        Canvas(o).apply { drawColor(0xFFFFFFFF.toInt()); drawBitmap(b, 0f, 0f, null) }
        return o
    }

    /** [meta] (solo PNG): textos tEXt con prompt, semilla, modelo… para poder reproducir la imagen. */
    private fun write(b: Bitmap, fmt: Int, quality: Int, out: OutputStream, meta: Map<String, String>? = null) {
        val (cf, _, _) = format(fmt)
        val src = if (fmt == 1) flatten(b) else b
        try {
            if (fmt == 0 && meta != null) {
                val bo = java.io.ByteArrayOutputStream(1 shl 20)
                if (!src.compress(cf, 100, bo)) error("compress")
                out.write(PngMeta.inject(bo.toByteArray(), meta))
            } else if (!src.compress(cf, quality.coerceIn(1, 100), out)) error("compress")
        } finally { if (src !== b) src.recycle() }
    }

    /** Guarda en Pictures/Storia (MediaStore; sin permisos desde Android 10). Devuelve la Uri o null si falla. */
    fun defaultName() = "Storia_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun cleanName(n: String?): String {
        val c = (n ?: "").replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.')
        return c.ifEmpty { defaultName() }.take(80)
    }

    /** Guarda en Pictures/Storia (MediaStore; sin permisos desde Android 10). Devuelve el nombre del archivo o null si falla. */
    fun save(ctx: Context, b: Bitmap, fmt: Int, quality: Int, baseName: String? = null, meta: Map<String, String>? = null): String? {
        val (_, mime, ext) = format(fmt)
        val clean = cleanName(baseName).removeSuffix(".$ext")
        val name = "$clean.$ext"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Storia")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
                try {
                    ctx.contentResolver.openOutputStream(uri)?.use { write(b, fmt, quality, it, meta) } ?: error("stream")
                    ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                } catch (e: Exception) { ctx.contentResolver.delete(uri, null, null); throw e }
                name
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Storia").apply { mkdirs() }
                var f = File(dir, name)
                var k = 1
                while (f.exists()) { f = File(dir, "$clean ($k).$ext"); k++ }
                f.outputStream().use { write(b, fmt, quality, it, meta) }
                MediaScannerConnection.scanFile(ctx, arrayOf(f.path), arrayOf(mime), null)
                f.name
            }
        } catch (_: Exception) { null }
    }

    /** Intent de compartir (FileProvider); la imagen se escribe en la caché. */
    /** Varias imágenes a la vez: [get] da la imagen n.º i (con sus metadatos) y se recicla tras escribirla. */
    fun shareMany(ctx: Context, n: Int, fmt: Int, quality: Int, get: (Int) -> Pair<Bitmap, Map<String, String>?>?): Intent? = try {
        val (_, mime, ext) = format(fmt)
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val uris = ArrayList<Uri>()
        for (i in 0 until n) {
            val (b, meta) = get(i) ?: continue
            val f = File(dir, "Storia_${i + 1}.$ext")
            f.outputStream().use { write(b, fmt, quality, it, meta) }
            b.recycle()
            uris.add(FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f))
        }
        if (uris.isEmpty()) null
        else Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
    } catch (_: Exception) { null }

    fun shareIntent(ctx: Context, b: Bitmap, fmt: Int, quality: Int, meta: Map<String, String>? = null): Intent? = try {
        val (_, mime, ext) = format(fmt)
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, "Storia.$ext")
        f.outputStream().use { write(b, fmt, quality, it, meta) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            null,
        )
    } catch (_: Exception) { null }
}
