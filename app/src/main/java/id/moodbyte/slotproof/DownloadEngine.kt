package id.moodbyte.slotproof

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID


/** Unduhan slot asal: cookie+Referer, blob/data via bridge, log+notifikasi. */

internal fun MainActivity.startDownloadForUrl(
    slot: Slot,
    url: String,
    userAgent: String?,
    contentDisposition: String?,
    mimeType: String?
) {
    when {
        url.startsWith("http://") || url.startsWith("https://") ->
            startHttpDownload(slot, url, userAgent, contentDisposition, mimeType, slotUrls[slot.id])
        url.startsWith("blob:") || url.startsWith("data:") ->
            startBlobDownload(slot, url, contentDisposition, mimeType)
        else -> {
            val entry = DownloadEntry(
                UUID.randomUUID().toString(), System.currentTimeMillis(), slot.name,
                URLUtil.guessFileName(url, contentDisposition, mimeType),
                "Gagal", t("Skema URL tidak didukung: ", "Unsupported URL scheme: ") +
                    (Uri.parse(url).scheme ?: "?"),
                url
            )
            store.addDownloadEntry(entry)
            toast(t("Unduhan gagal: skema tidak didukung", "Download failed: unsupported scheme"))
        }
    }
}

internal fun MainActivity.cookieForSlot(slot: Slot, url: String): String? {
    return try {
        if (multiProfileSupported) {
            ProfileStore.getInstance()
                .getProfile(slot.profileName)?.cookieManager?.getCookie(url)
        } else {
            CookieManager.getInstance().getCookie(url)
        }
    } catch (e: Exception) {
        null
    }
}

internal fun MainActivity.startHttpDownload(
    slot: Slot,
    url: String,
    userAgent: String?,
    contentDisposition: String?,
    mimeType: String?,
    referer: String?
) {
    val fileName = Downloads.sanitizeFileName(
        URLUtil.guessFileName(url, contentDisposition, mimeType)
    )
    requestLegacyStoragePermissionIfNeeded()
    val entryId = UUID.randomUUID().toString()
    store.addDownloadEntry(
        DownloadEntry(
            entryId, System.currentTimeMillis(), slot.name,
            fileName, "Mengunduh", "", url
        )
    )
    store.recordActivity()
    toast(t("Mengunduh $fileName…", "Downloading $fileName…"))
    val ua = userAgent ?: webViews[slot.id]?.settings?.userAgentString
    downloadExecutor.execute {
        try {
            val saved = Downloads.downloadHttp(
                context = this,
                url = url,
                fileName = fileName,
                mimeType = mimeType,
                userAgent = ua,
                referer = referer,
                cookieFor = { target -> cookieForSlot(slot, target) },
                onProgress = { downloaded, total ->
                    notifyDownloadProgress(entryId, fileName, downloaded, total)
                }
            )
            store.updateDownloadEntry(entryId, "Selesai", saved.displayPath)
            handler.post {
                if (destroyed) return@post
                notifyDownloadDone(entryId, fileName, true, saved.displayPath, saved.uri, mimeType)
                toast(t("Unduhan selesai: ${saved.displayPath}", "Download done: ${saved.displayPath}"))
            }
        } catch (e: Exception) {
            val reason = e.message ?: e.javaClass.simpleName
            store.updateDownloadEntry(entryId, "Gagal", reason)
            handler.post {
                if (destroyed) return@post
                notifyDownloadDone(entryId, fileName, false, reason, null, mimeType)
                toast(t("Unduhan gagal: $reason", "Download failed: $reason"))
            }
        }
    }
}

internal fun MainActivity.startBlobDownload(
    slot: Slot,
    url: String,
    contentDisposition: String?,
    mimeType: String?
) {
    val webView = webViews[slot.id]
    if (webView == null) {
        toast(t("Slot ${slot.name} tertutup, buka dulu untuk unduh blob.", "Slot closed."))
        return
    }
    val fileName = Downloads.sanitizeFileName(
        URLUtil.guessFileName(url, contentDisposition, mimeType)
            .ifBlank { "unduhan" }
    )
    // Log dibuat bridge saat start/fail supaya nama final konsisten.
    webView.evaluateJavascript(JsSnippets.fetchBlobToBridge(url, fileName), null)
    toast(t("Mengunduh $fileName dari halaman…", "Downloading $fileName from page…"))
}

internal fun MainActivity.downloadNotificationManager(): NotificationManager {
    val manager = getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        manager.createNotificationChannel(
            NotificationChannel(
                "musenatix_download", t("Unduhan MetaMuse", "MetaMuse downloads"),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }
    return manager
}

internal fun MainActivity.notifyDownloadProgress(entryId: String, fileName: String, downloaded: Long, total: Long) {
    try {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, "musenatix_download")
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        val percent = if (total > 0) (downloaded * 100 / total).toInt() else 0
        builder.setContentTitle(fileName)
            .setContentText(
                if (total > 0) "$percent% (${downloaded / 1024} KB / ${total / 1024} KB)"
                else "${downloaded / 1024} KB"
            )
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, percent, total <= 0)
        downloadNotificationManager().notify(entryId.hashCode(), builder.build())
    } catch (e: Exception) {
        // Notifikasi ditolak user: unduhan tetap jalan, log tetap tercatat.
    }
}

internal fun MainActivity.notifyDownloadDone(
    entryId: String,
    fileName: String,
    ok: Boolean,
    detail: String,
    uri: Uri?,
    mimeType: String?
) {
    try {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, "musenatix_download")
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        builder.setContentTitle(
            if (ok) t("Unduhan selesai", "Download done")
            else t("Unduhan gagal", "Download failed")
        )
            .setContentText("$fileName • $detail")
            .setSmallIcon(
                if (ok) android.R.drawable.stat_sys_download_done
                else android.R.drawable.stat_notify_error
            )
            .setAutoCancel(true)
        if (ok && uri != null) {
            val open = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            builder.setContentIntent(
                PendingIntent.getActivity(
                    this, entryId.hashCode(), open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        }
        downloadNotificationManager().notify(entryId.hashCode(), builder.build())
    } catch (e: Exception) {
        // Abaikan: toast + log sudah memberi tahu user.
    }
}

// ---------- Kelola slot ----------

/** Bridge blob:/data: — chunk base64 dari halaman slot asal. */
internal class DownloadBridge(private val act: MainActivity, private val slotId: String) {
    private val buffers = mutableMapOf<String, ByteArrayOutputStream>()
    private val mimes = mutableMapOf<String, String>()
    private val entryIds = mutableMapOf<String, String>()

    @JavascriptInterface
    fun start(fileName: String, mimeType: String, totalBytes: Int) {
        val slot = act.slots.firstOrNull { it.id == slotId } ?: return
        val entryId = UUID.randomUUID().toString()
        synchronized(buffers) {
            buffers[fileName] = ByteArrayOutputStream()
            mimes[fileName] = mimeType
            entryIds[fileName] = entryId
        }
        act.store.addDownloadEntry(
            DownloadEntry(
                entryId, System.currentTimeMillis(), slot.name,
                fileName, "Mengunduh", "blob/data $totalBytes byte", "blob:"
            )
        )
        act.store.recordActivity()
    }

    @JavascriptInterface
    fun chunk(fileName: String, base64: String) {
        synchronized(buffers) {
            val buffer = buffers[fileName] ?: return
            if (buffer.size() > 64 * 1024 * 1024) return
            try {
                buffer.write(Base64.decode(base64, Base64.DEFAULT))
            } catch (e: Exception) {
                // Potongan rusak: finish akan menyimpan apa adanya / fail dari JS.
            }
        }
    }

    @JavascriptInterface
    fun finish(fileName: String) {
        val slot = act.slots.firstOrNull { it.id == slotId } ?: return
        val bytes: ByteArray
        val mime: String?
        val entryId: String?
        synchronized(buffers) {
            bytes = buffers.remove(fileName)?.toByteArray() ?: ByteArray(0)
            mime = mimes.remove(fileName)
            entryId = entryIds.remove(fileName)
        }
        act.downloadExecutor.execute {
            try {
                if (bytes.isEmpty()) throw Downloads.DownloadException("File blob kosong")
                val saved = Downloads.saveBytes(act, fileName, mime, bytes)
                if (entryId != null) {
                    act.store.updateDownloadEntry(entryId, "Selesai", saved.displayPath)
                }
                act.handler.post {
                    if (act.destroyed) return@post
                    if (entryId != null) {
                        act.notifyDownloadDone(entryId, fileName, true, saved.displayPath, saved.uri, mime)
                    }
                    act.toast(act.t("Unduhan selesai: ${saved.displayPath}", "Download done: ${saved.displayPath}"))
                }
            } catch (e: Exception) {
                val reason = e.message ?: e.javaClass.simpleName
                if (entryId != null) act.store.updateDownloadEntry(entryId, "Gagal", reason)
                act.handler.post {
                    if (!act.destroyed) act.toast(act.t("Unduhan gagal: $reason", "Download failed: $reason"))
                }
            }
        }
    }

    @JavascriptInterface
    fun fail(fileName: String, reason: String) {
        val slot = act.slots.firstOrNull { it.id == slotId } ?: return
        val entryId: String?
        synchronized(buffers) {
            buffers.remove(fileName)
            mimes.remove(fileName)
            entryId = entryIds.remove(fileName)
        }
        if (entryId != null) {
            act.store.updateDownloadEntry(entryId, "Gagal", reason)
        } else {
            act.store.addDownloadEntry(
                DownloadEntry(
                    UUID.randomUUID().toString(), System.currentTimeMillis(), slot.name,
                    fileName, "Gagal", reason, "blob:"
                )
            )
        }
        act.handler.post {
            if (!act.destroyed) act.toast(act.t("Unduhan gagal: $reason", "Download failed: $reason"))
        }
    }
}
