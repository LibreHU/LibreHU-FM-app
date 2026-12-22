package org.librehu.fm.web

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import org.librehu.fm.RadioBrowser
import org.librehu.fm.lruMap
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Small logos of the station lists: in memory, then in the app's cache folder (Android may empty it), else
 * downloaded, four at a time. An address that gives no picture is not asked again for a day.
 */
object WebThumbs {
    private const val PX = 128
    private const val TIMEOUT_MS = 4_000
    private const val RETRY_MS = 24L * 3600 * 1000
    private const val MAX_FILES = 800
    private const val KEPT_FILES = 600

    /** 128 x 128 pictures of 64 KB: 8 MB at most. */
    private val memory = lruMap<String, Bitmap>(128)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(4)

    /** The logo at [url] when it is already in memory (first frame of a row). */
    fun cached(url: String): Bitmap? = if (url.isBlank()) null else memory[url]

    /** Logo of [st]: the one chosen by hand, the kept one, or downloaded when [download]. */
    suspend fun load(
        context: Context,
        st: WebStation,
        download: Boolean,
    ): Bitmap? =
        withContext(io) {
            WebLogos.manualFile(context, st.id)?.let { f ->
                val key = "${f.path}/${f.lastModified()}"
                return@withContext memory[key] ?: BitmapFactory.decodeFile(f.path)?.let(::small)?.also { memory[key] = it }
            }
            val url = st.logoUrl
            if (url.isBlank()) return@withContext null
            memory[url]?.let { return@withContext it }
            val file = file(context, url)
            if (file.length() > 0) return@withContext BitmapFactory.decodeFile(file.path)?.also { memory[url] = it }
            if (!download || (file.exists() && System.currentTimeMillis() - file.lastModified() in 0 until RETRY_MS)) return@withContext null
            val bitmap = runCatching { RadioBrowser.Http(context, TIMEOUT_MS).logo(url) }.getOrNull()?.let(::small)
            keep(file, bitmap)
            bitmap?.also { memory[url] = it }
        }

    /** The picture on the disk; an empty file when the address gave none. */
    private fun keep(
        file: File,
        bitmap: Bitmap?,
    ) {
        try {
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { bitmap?.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(file)
            val all = file.parentFile?.listFiles().orEmpty()
            if (all.size > MAX_FILES) all.sortedBy { it.lastModified() }.take(all.size - KEPT_FILES).forEach { it.delete() }
        } catch (_: IOException) {
            // Disk full: shown from the memory.
        }
    }

    private fun small(b: Bitmap): Bitmap {
        val k = PX.toFloat() / maxOf(b.width, b.height)
        return if (k >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
    }

    private fun file(
        context: Context,
        url: String,
    ): File {
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, "web_thumbs").apply { mkdirs() }, "$name.png")
    }
}
