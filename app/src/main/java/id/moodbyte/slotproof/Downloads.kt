package id.moodbyte.slotproof

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pengunduh internal Musenatix v3.
 *
 * Kenapa bukan DownloadManager: DownloadManager tidak membawa sesi login slot
 * dengan benar (cookie slot salah, tanpa Referer) dan blob:/data: gagal total.
 * Di sini unduhan http(s) berjalan di thread aplikasi dengan cookie profile
 * slot ASAL unduhan + User-Agent WebView + Referer halaman asal, mengikuti
 * redirect manual supaya cookie diperbarui per URL tujuan.
 *
 * Hasil disimpan ke Downloads/Musenatix lewat MediaStore (Android 10+),
 * fallback file publik lama + media scan untuk Android 9 ke bawah.
 */
object Downloads {

    data class Saved(val uri: Uri?, val displayPath: String)

    class DownloadException(message: String) : Exception(message)

    /**
     * Unduh http(s) sinkron — panggil dari thread latar.
     * cookieFor: cookie header untuk URL tertentu dari profile slot asal.
     * onProgress: (byteTerunduh, totalByteAtauMinus1), dipanggil berkala.
     */
    fun downloadHttp(
        context: Context,
        url: String,
        fileName: String,
        mimeType: String?,
        userAgent: String?,
        referer: String?,
        cookieFor: (String) -> String?,
        onProgress: (Long, Long) -> Unit
    ): Saved {
        var currentUrl = url
        var redirects = 0
        while (true) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20000
                readTimeout = 60000
                setRequestProperty("Accept", "*/*")
                if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                val cookie = cookieFor(currentUrl)
                if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
            }
            try {
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val location = conn.getHeaderField("Location")
                        ?: throw DownloadException("Redirect HTTP $code tanpa Location")
                    redirects++
                    if (redirects > 5) throw DownloadException("Terlalu banyak redirect")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    throw DownloadException("Server menjawab HTTP $code")
                }
                val total = conn.contentLengthLong
                val effectiveMime = mimeType?.takeIf { it.isNotBlank() && it != "*/*" }
                    ?: conn.contentType?.substringBefore(";")?.trim()
                return saveStream(context, fileName, effectiveMime, conn.inputStream, total, onProgress)
            } finally {
                conn.disconnect()
            }
        }
    }

    /** Simpan byte hasil bridge blob:/data: ke Downloads/Musenatix. Thread latar. */
    fun saveBytes(context: Context, fileName: String, mimeType: String?, bytes: ByteArray): Saved {
        return saveStream(context, fileName, mimeType, bytes.inputStream(), bytes.size.toLong()) { _, _ -> }
    }

    private fun saveStream(
        context: Context,
        fileName: String,
        mimeType: String?,
        input: InputStream,
        total: Long,
        onProgress: (Long, Long) -> Unit
    ): Saved {
        val safeName = sanitizeFileName(fileName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStore(context, safeName, mimeType, input, total, onProgress)
        } else {
            saveLegacy(context, safeName, input, total, onProgress)
        }
    }

    private fun saveViaMediaStore(
        context: Context,
        fileName: String,
        mimeType: String?,
        input: InputStream,
        total: Long,
        onProgress: (Long, Long) -> Unit
    ): Saved {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            if (!mimeType.isNullOrBlank()) put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(
                MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/Musenatix"
            )
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw DownloadException("MediaStore menolak membuat file unduhan")
        try {
            val out = resolver.openOutputStream(uri)
                ?: throw DownloadException("Tidak bisa membuka file unduhan untuk ditulis")
            out.use { copyWithProgress(input, it, total, onProgress) }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return Saved(uri, "Download/Musenatix/$fileName")
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) { }
            throw if (e is DownloadException) e
            else DownloadException(e.message ?: "Gagal menyimpan file")
        }
    }

    private fun saveLegacy(
        context: Context,
        fileName: String,
        input: InputStream,
        total: Long,
        onProgress: (Long, Long) -> Unit
    ): Saved {
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Musenatix"
        )
        if (!dir.exists() && !dir.mkdirs()) {
            throw DownloadException("Folder Download/Musenatix tidak bisa dibuat")
        }
        var target = File(dir, fileName)
        var counter = 1
        while (target.exists()) {
            val dot = fileName.lastIndexOf('.')
            val renamed = if (dot > 0) {
                fileName.substring(0, dot) + " ($counter)" + fileName.substring(dot)
            } else {
                "$fileName ($counter)"
            }
            target = File(dir, renamed)
            counter++
        }
        try {
            FileOutputStream(target).use { copyWithProgress(input, it, total, onProgress) }
        } catch (e: Exception) {
            try { target.delete() } catch (_: Exception) { }
            throw DownloadException(e.message ?: "Gagal menyimpan file")
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
        return Saved(Uri.fromFile(target), "Download/Musenatix/${target.name}")
    }

    private fun copyWithProgress(
        input: InputStream,
        out: OutputStream,
        total: Long,
        onProgress: (Long, Long) -> Unit
    ) {
        val buffer = ByteArray(64 * 1024)
        var downloaded = 0L
        var lastReport = 0L
        input.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                downloaded += read
                val now = System.currentTimeMillis()
                if (now - lastReport >= 400) {
                    lastReport = now
                    onProgress(downloaded, total)
                }
            }
        }
        out.flush()
        onProgress(downloaded, total)
    }

    fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim()
        return cleaned.ifBlank { "unduhan" }.take(180)
    }
}
