package com.cbreader.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.IInStream
import net.sf.sevenzipjbinding.ISeekableStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Pages of one comic. Not thread-safe: call from a single worker thread. */
interface PageSource : Closeable {
    val count: Int
    fun decode(i: Int, maxW: Int, maxH: Int): Bitmap?
}

val COMIC_EXTENSIONS = setOf("cbz", "cbr", "cb7", "cbt", "zip", "rar", "7z", "tar", "pdf", "epub")
private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "heic", "heif")

/** Detects the format from the file's bytes, so a mislabelled .cbr that is really a zip still opens. */
fun openPageSource(ctx: Context, uri: Uri): PageSource {
    val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: error("Can't open $uri")
    try {
        val ch = FileInputStream(pfd.fileDescriptor).channel
        val head = ByteBuffer.allocate(4)
        ch.read(head, 0)
        return if (String(head.array(), Charsets.ISO_8859_1) == "%PDF") PdfSource(pfd) else ArchiveSource(pfd, ch)
    } catch (e: Exception) {
        pfd.close()
        throw e
    }
}

private class PdfSource(pfd: ParcelFileDescriptor) : PageSource {
    private val renderer = PdfRenderer(pfd) // owns and closes pfd
    override val count = renderer.pageCount

    override fun decode(i: Int, maxW: Int, maxH: Int): Bitmap = renderer.openPage(i).use { page ->
        val s = minOf(maxW.toFloat() / page.width, maxH.toFloat() / page.height)
        val bmp = Bitmap.createBitmap((page.width * s).toInt().coerceAtLeast(1), (page.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        bmp
    }

    override fun close() = renderer.close()
}

// ponytail: extractSlow re-reads solid RAR/7z archives from the start for every page; cache extracted bytes if big solid CBRs feel slow.
private class ArchiveSource(private val pfd: ParcelFileDescriptor, private val ch: FileChannel) : PageSource {
    private val archive: IInArchive = SevenZip.openInArchive(null, object : IInStream {
        override fun seek(offset: Long, seekOrigin: Int): Long {
            val pos = when (seekOrigin) {
                ISeekableStream.SEEK_SET -> offset
                ISeekableStream.SEEK_CUR -> ch.position() + offset
                else -> ch.size() + offset
            }
            ch.position(pos)
            return pos
        }

        override fun read(data: ByteArray): Int = ch.read(ByteBuffer.wrap(data)).coerceAtLeast(0)
        override fun close() {}
    })

    private val entries: List<Int> = (0 until archive.numberOfItems)
        .filter { archive.getProperty(it, PropID.IS_FOLDER) != true }
        .map { it to (archive.getProperty(it, PropID.PATH) as? String ?: "") }
        .filter { (_, path) -> isPage(path) }
        .sortedWith { a, b -> naturalCompare(a.second, b.second) }
        .map { it.first }

    override val count = entries.size

    override fun decode(i: Int, maxW: Int, maxH: Int): Bitmap? {
        val out = ByteArrayOutputStream()
        archive.extractSlow(entries[i]) { data -> out.write(data); data.size }
        val bytes = out.toByteArray()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxW && o.outHeight / (sample * 2) >= maxH) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        // inSampleSize only halves; finish the job so pages never exceed the size the cache budgeted for.
        val s = minOf(maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
        if (s >= 1f) return bmp
        return Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1), (bmp.height * s).toInt().coerceAtLeast(1), true).also { if (it !== bmp) bmp.recycle() }
    }

    override fun close() {
        archive.close()
        pfd.close()
    }
}

private fun isPage(path: String): Boolean {
    val name = path.substringAfterLast('/').substringAfterLast('\\')
    return !path.contains("__MACOSX") && !name.startsWith(".") &&
        name.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
}

private val CHUNK = Regex("\\d+|\\D+")

/** "page2.jpg" before "page10.jpg". */
fun naturalCompare(a: String, b: String): Int {
    val ta = CHUNK.findAll(a.lowercase()).map { it.value }.toList()
    val tb = CHUNK.findAll(b.lowercase()).map { it.value }.toList()
    for (k in 0 until minOf(ta.size, tb.size)) {
        val x = ta[k]
        val y = tb[k]
        val c = if (x[0].isDigit() && y[0].isDigit()) x.toBigInteger().compareTo(y.toBigInteger()) else x.compareTo(y)
        if (c != 0) return c
    }
    return ta.size - tb.size
}
