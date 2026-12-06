package com.dskmusic.storia.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.data.Chat
import com.dskmusic.storia.data.Story
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min

/** Exportación de historias y chats: PDF en formato libro, texto (Markdown) y ZIP completo (PDF + textos + imágenes + audios). */
object Exporter {
    private const val W = 420      // página tipo libro de bolsillo (puntos)
    private const val H = 595
    private const val M = 40

    private fun decode(f: File?, limit: Int): Bitmap? {
        if (f == null || !f.isFile) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= limit) s *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }

    private fun safe(n: String) = n.replace(Regex("[^\\p{L}\\p{N}_ -]"), "").trim().replace(' ', '_').take(48).ifEmpty { "Storia" }

    private fun outDir(ctx: Context) = File(ctx.cacheDir, "export").apply { mkdirs() }

    // ---------- PDF ----------

    private class Book(val serif: Typeface = Typeface.SERIF) {
        val doc = PdfDocument()
        var page: PdfDocument.Page? = null
        var c: Canvas = Canvas()
        var y = M.toFloat()
        var n = 0
        val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = serif; textSize = 11f; color = 0xFF222222.toInt() }
        val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(serif, Typeface.BOLD); textSize = 11f; color = 0xFF222222.toInt() }
        val italic = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(serif, Typeface.ITALIC); textSize = 10f; color = 0xFF6A4FB3.toInt() }
        val h1 = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(serif, Typeface.BOLD); textSize = 24f; color = 0xFF111111.toInt() }
        val h2 = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(serif, Typeface.BOLD); textSize = 15f; color = 0xFF111111.toInt() }
        val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = serif; textSize = 9f; color = 0xFF777777.toInt() }

        fun newPage() {
            finish(); n++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, n).create()); c = page!!.canvas; y = M.toFloat()
        }
        fun finish() { page?.let { doc.finishPage(it) }; page = null }

        private fun layout(s: String, p: TextPaint, width: Int, align: Layout.Alignment) =
            StaticLayout.Builder.obtain(s, 0, s.length, p, width).setAlignment(align).setLineSpacing(2f, 1f).build()

        /** Texto que fluye entre páginas, línea a línea. */
        fun text(s: String, p: TextPaint, gap: Float = 8f, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, x: Float = M.toFloat(), width: Int = W - 2 * M) {
            if (s.isBlank()) return
            if (page == null) newPage()
            val l = layout(s, p, width, align)
            for (i in 0 until l.lineCount) {
                val top = l.getLineTop(i); val bot = l.getLineBottom(i); val h = bot - top
                if (y + h > H - M) newPage()
                c.save(); c.translate(x, y - top); c.clipRect(0f, top.toFloat(), width.toFloat(), bot.toFloat()); l.draw(c); c.restore()
                y += h
            }
            y += gap
        }

        fun image(b: Bitmap?, maxH: Float = 250f) {
            if (b == null) return
            if (page == null) newPage()
            val s = min((W - 2 * M) / b.width.toFloat(), maxH / b.height)
            val dw = b.width * s; val dh = b.height * s
            if (y + dh > H - M) newPage()
            c.drawBitmap(b, null, RectF(W / 2f - dw / 2, y, W / 2f + dw / 2, y + dh), Paint(Paint.FILTER_BITMAP_FLAG))
            y += dh + 10
        }

        /** Imagen a toda la anchura de la página, recortada al centro (portadas). */
        fun cover(b: Bitmap, height: Float) {
            val s = max(W / b.width.toFloat(), height / b.height)
            val sw = W / s; val sh = height / s
            val sx = (b.width - sw) / 2; val sy = (b.height - sh) / 2
            c.drawBitmap(b, Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt()), RectF(0f, 0f, W.toFloat(), height), Paint(Paint.FILTER_BITMAP_FLAG))
        }

        /** Fila: miniatura a la izquierda, título y texto a la derecha. */
        fun row(thumb: Bitmap?, title: String, text: String) {
            if (page == null) newPage()
            val tw = 56
            val width = W - 2 * M - tw - 12
            val lt = layout(title, bold, width, Layout.Alignment.ALIGN_NORMAL)
            val lb = layout(text, body, width, Layout.Alignment.ALIGN_NORMAL)
            val h = max(tw, lt.height + lb.height + 4)
            if (y + h > H - M) newPage()
            if (thumb != null) {
                val s = max(tw / thumb.width.toFloat(), tw / thumb.height.toFloat())
                val sw = tw / s; val sh = tw / s
                val sx = (thumb.width - sw) / 2; val sy = (thumb.height - sh) / 2
                c.drawBitmap(thumb, Rect(sx.toInt(), sy.toInt(), (sx + sw).toInt(), (sy + sh).toInt()), RectF(M.toFloat(), y, M + tw.toFloat(), y + tw), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            c.save(); c.translate(M + tw + 12f, y); lt.draw(c); c.translate(0f, lt.height + 4f); lb.draw(c); c.restore()
            y += h + 12
        }

        fun write(out: File) { finish(); out.outputStream().use { doc.writeTo(it) }; doc.close() }
    }

    fun storyPdf(ctx: Context, s: Story): File {
        val st = StoriaApp.store
        val b = Book()
        // portada
        b.newPage()
        val cov = decode(s.cover.takeIf { it.isNotEmpty() }?.let { st.media(s.id, it) }, 1200)
        val titleY: Float
        if (cov != null) { b.cover(cov, H * 0.66f); cov.recycle(); titleY = H * 0.70f } else titleY = H * 0.30f
        b.y = titleY
        b.text(s.title, b.h1, 10f, Layout.Alignment.ALIGN_CENTER)
        if (s.tone.isNotBlank()) b.text(s.tone, b.italic, 6f, Layout.Alignment.ALIGN_CENTER)
        b.y = H - M - 10f
        b.text("Storia by DSK", b.small, 0f, Layout.Alignment.ALIGN_CENTER)
        // personajes
        b.newPage()
        b.text(ctx.getString(R.string.export_characters), b.h2, 14f)
        if (s.setting.isNotBlank()) b.text(s.setting, b.body, 14f)
        s.chars.forEach { c ->
            val t = decode(c.img.takeIf { it.isNotEmpty() }?.let { st.media(s.id, it) }, 300)
            b.row(t, c.name, c.desc); t?.recycle()
        }
        // capítulos
        s.turns.forEachIndexed { i, t ->
            b.newPage()
            b.text(ctx.getString(R.string.export_chapter, i + 1), b.h2, 8f)
            if (i > 0 && t.action.isNotBlank()) b.text("› ${t.action}", b.italic, 6f)
            b.text(t.narration, b.body, 10f)
            val img = decode(t.img.takeIf { it.isNotEmpty() }?.let { st.media(s.id, it) }, 900)
            b.image(img); img?.recycle()
        }
        val out = File(outDir(ctx), "${safe(s.title)}.pdf")
        b.write(out)
        return out
    }

    fun chatPdf(ctx: Context, chat: Chat): File {
        val st = StoriaApp.store
        val ch = st.character(chat.charId)
        val name = ch?.name ?: chat.title
        val b = Book()
        b.newPage()
        val por = decode(ch?.takeIf { it.portrait }?.let { st.media(it.id, "portrait.jpg") }, 1000)
        if (por != null) { b.cover(por, H * 0.62f); por.recycle(); b.y = H * 0.66f } else b.y = H * 0.30f
        b.text(name, b.h1, 8f, Layout.Alignment.ALIGN_CENTER)
        b.text(java.text.DateFormat.getDateInstance().format(java.util.Date(chat.created)), b.small, 0f, Layout.Alignment.ALIGN_CENTER)
        b.newPage()
        chat.msgs.forEach { m ->
            b.text(if (m.role == "user") ctx.getString(R.string.export_you) else name, b.bold, 2f)
            b.text(m.text, b.body, 8f)
            val img = decode(m.img.takeIf { it.isNotEmpty() }?.let { st.media(chat.id, it) }, 900)
            b.image(img, 220f); img?.recycle()
        }
        val out = File(outDir(ctx), "${safe(name)}_chat.pdf")
        b.write(out)
        return out
    }

    // ---------- texto ----------

    fun storyText(ctx: Context, s: Story): String = buildString {
        append("# ${s.title}\n\n")
        if (s.tone.isNotBlank()) append("*${s.tone}*\n\n")
        if (s.setting.isNotBlank()) append("${s.setting}\n\n")
        if (s.goal.isNotBlank()) append("**${ctx.getString(R.string.export_goal)}:** ${s.goal}\n\n")
        append("## ${ctx.getString(R.string.export_characters)}\n\n")
        s.chars.forEach { append("- **${it.name}**: ${it.desc}\n") }
        s.turns.forEachIndexed { i, t ->
            append("\n## ${ctx.getString(R.string.export_chapter, i + 1)}\n\n")
            if (i > 0 && t.action.isNotBlank()) append("> ${t.action}\n\n")
            append("${t.narration}\n")
        }
    }

    fun storyTextFile(ctx: Context, s: Story): File = File(outDir(ctx), "${safe(s.title)}.md").also { it.writeText(storyText(ctx, s)) }

    fun chatText(ctx: Context, chat: Chat): String {
        val name = StoriaApp.store.character(chat.charId)?.name ?: chat.title
        return buildString {
            append("# $name\n\n")
            chat.msgs.forEach { append("**${if (it.role == "user") ctx.getString(R.string.export_you) else name}:** ${it.text}\n\n") }
        }
    }

    fun chatTextFile(ctx: Context, chat: Chat): File {
        val name = StoriaApp.store.character(chat.charId)?.name ?: chat.title
        return File(outDir(ctx), "${safe(name)}_chat.md").also { it.writeText(chatText(ctx, chat)) }
    }

    // ---------- ZIP completo ----------

    private fun ZipOutputStream.add(name: String, f: File) { if (f.isFile) { putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(this) }; closeEntry() } }
    private fun ZipOutputStream.add(name: String, text: String) { putNextEntry(ZipEntry(name)); write(text.toByteArray()); closeEntry() }

    /** Todo lo que la IA ha generado para la historia, por secciones (título, texto). Puede contener spoilers. */
    fun storyMaterialSections(ctx: Context, s: Story): List<Pair<String, String>> = buildList {
        fun g(r: Int) = ctx.getString(r)
        add(g(R.string.mat_s_idea) to listOf(s.idea, s.genre).filter { it.isNotBlank() }.joinToString("\n"))
        add(g(R.string.mat_s_world) to listOf(s.title, s.tone, s.setting).filter { it.isNotBlank() }.joinToString("\n\n"))
        add(g(R.string.mat_s_goal) to s.goal)
        add(g(R.string.mat_s_rules) to s.rules)
        add(g(R.string.mat_s_chars) to s.chars.joinToString("\n\n") { c -> "${c.name} (${c.gender})\n${c.look.ifBlank { c.desc }}\n[image prompt] ${c.desc}" })
        add(g(R.string.mat_s_summary) to s.summary)
        add(g(R.string.mat_s_state) to s.state)
        add(g(R.string.mat_s_options) to s.turns.mapIndexedNotNull { i, t -> if (t.options.isEmpty()) null else "${i + 1}. " + t.options.joinToString("  |  ") }.joinToString("\n"))
        add(g(R.string.mat_s_images) to s.turns.mapIndexedNotNull { i, t -> if (t.imgPrompt.isBlank()) null else "${i + 1}. ${t.imgPrompt}" }.joinToString("\n"))
    }.filter { it.second.isNotBlank() }

    fun storyMaterial(ctx: Context, s: Story): String = "# ${ctx.getString(R.string.mat_title)}: ${s.title}\n\n> ${ctx.getString(R.string.mat_spoilers)}\n\n" +
        storyMaterialSections(ctx, s).joinToString("\n\n") { "## ${it.first}\n\n${it.second}" } + "\n"

    fun storyMaterialFile(ctx: Context, s: Story): File = File(outDir(ctx), "${safe(s.title)}_material.md").also { it.writeText(storyMaterial(ctx, s)) }

    fun storyZip(ctx: Context, s: Story, material: Boolean = false): File {
        val st = StoriaApp.store
        val pdf = storyPdf(ctx, s)
        val out = File(outDir(ctx), "${safe(s.title)}${if (material) "_material" else ""}.zip")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            if (material) z.add("material.md", storyMaterial(ctx, s))
            z.add(pdf.name, pdf)
            z.add("${safe(s.title)}.md", storyText(ctx, s))
            if (s.cover.isNotEmpty()) z.add("images/cover.jpg", st.media(s.id, s.cover))
            s.chars.forEachIndexed { i, c -> if (c.img.isNotEmpty()) z.add("images/character_${i + 1}_${safe(c.name)}.jpg", st.media(s.id, c.img)) }
            s.turns.forEachIndexed { i, t ->
                val n = "%02d".format(i + 1)
                if (t.img.isNotEmpty()) z.add("images/chapter_$n.jpg", st.media(s.id, t.img))
                if (t.audio.isNotEmpty()) z.add("audio/chapter_$n.wav", st.media(s.id, t.audio))
            }
        }
        return out
    }

    fun chatZip(ctx: Context, chat: Chat): File {
        val st = StoriaApp.store
        val ch = st.character(chat.charId)
        val name = ch?.name ?: chat.title
        val pdf = chatPdf(ctx, chat)
        val out = File(outDir(ctx), "${safe(name)}_chat.zip")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            z.add(pdf.name, pdf)
            z.add("${safe(name)}_chat.md", chatText(ctx, chat))
            if (ch?.portrait == true) z.add("images/portrait.jpg", st.media(ch.id, "portrait.jpg"))
            chat.msgs.forEachIndexed { i, m ->
                val n = "%03d".format(i + 1)
                if (m.img.isNotEmpty()) z.add("images/message_$n.jpg", st.media(chat.id, m.img))
                if (m.audio.isNotEmpty()) z.add("audio/message_$n.wav", st.media(chat.id, m.audio))
            }
        }
        return out
    }

    // ---------- entrega ----------

    private fun mime(f: File) = when (f.extension) { "pdf" -> "application/pdf"; "zip" -> "application/zip"; else -> "text/plain" }

    fun shareIntent(ctx: Context, f: File): Intent {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(mime(f)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            f.name,
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Copia el archivo a Descargas/Storia. En Android 9 o anterior no se guarda directamente (se usa Compartir). */
    fun saveToDownloads(ctx: Context, f: File): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return runCatching {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, mime(f))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Storia")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return false
            ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
            true
        }.getOrDefault(false)
    }
}
