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


/** Pembuatan WebView slot + client/chrome/listener. Link http/https tetap di slot asal; popup diarahkan ke slot sama. */

@SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
internal fun MainActivity.ensureWebView(slot: Slot): WebView {
    webViews[slot.id]?.let {
        warmOrder.remove(slot.id); warmOrder.add(slot.id)
        return it
    }
    val webView = WebView(this)
    if (multiProfileSupported) {
        // Profile WAJIB dipasang sebelum loadUrl apa pun.
        val profile = ProfileStore.getInstance().getOrCreateProfile(slot.profileName)
        WebViewCompat.setProfile(webView, slot.profileName)
        profile.cookieManager.apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
    } else {
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
    }
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        displayZoomControls = false
        mediaPlaybackRequiresUserGesture = true
        allowFileAccess = false
        allowContentAccess = true
        // Popup target=_blank / window.open ditangani onCreateWindow,
        // diarahkan tetap ke slot asal supaya sesi login tidak hilang.
        setSupportMultipleWindows(true)
        javaScriptCanOpenWindowsAutomatically = true
    }
    webView.webViewClient = SlotWebViewClient(this, slot.id)
    webView.webChromeClient = SlotChromeClient(this, slot.id)
    // DownloadListener terikat slot ASAL, bukan slot aktif.
    webView.setDownloadListener(SlotDownloadListener(this, slot.id))
    webView.addJavascriptInterface(DownloadBridge(this, slot.id), "MetaMuseDownload")
    webView.setOnLongClickListener { view ->
        val hit = (view as WebView).hitTestResult
        val extra = hit.extra
        if (!extra.isNullOrBlank() &&
            (hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
                hit.type == WebView.HitTestResult.IMAGE_TYPE)
        ) {
            showLinkActions(slot, extra)
            true
        } else {
            false
        }
    }
    webView.visibility = if (slot.id == activeSlotId) View.VISIBLE else View.GONE
    container.addView(
        webView,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    )
    webViews[slot.id] = webView
    warmOrder.remove(slot.id); warmOrder.add(slot.id)
    webView.loadUrl(HOME_URL)
    enforceWarmLimit(keepSlotId = slot.id)
    return webView
}

internal fun MainActivity.showLinkActions(slot: Slot, url: String) {
    val isHttp = url.startsWith("http://") || url.startsWith("https://")
    val actions = mutableListOf(
        t("Buka di slot ini", "Open in this slot"),
        t("Salin link", "Copy link"),
        t("Buka di browser eksternal", "Open in external browser")
    )
    if (isHttp || url.startsWith("blob:") || url.startsWith("data:")) {
        actions.add(t("Unduh", "Download"))
    }
    AlertDialog.Builder(this)
        .setTitle(url.take(120))
        .setItems(actions.toTypedArray()) { _, which ->
            when (which) {
                0 -> {
                    ensureWebView(slot).loadUrl(url)
                    openSlot(slot.id)
                }
                1 -> {
                    copyToClipboard(url)
                    toast(t("Link disalin", "Link copied"))
                }
                2 -> openExternal(Uri.parse(url))
                3 -> startDownloadForUrl(slot, url, null, null, null)
            }
        }
        .setNegativeButton(t("Batal", "Cancel"), null)
        .show()
}

internal fun MainActivity.openExternal(uri: Uri): Boolean {
    return try {
        startActivity(Intent(Intent.ACTION_VIEW, uri))
        true
    } catch (e: Exception) {
        Toast.makeText(
            this,
            t("Tidak ada aplikasi untuk membuka link ini", "No app can open this link"),
            Toast.LENGTH_SHORT
        ).show()
        true
    }
}

internal class SlotWebViewClient(private val act: MainActivity, private val slotId: String) : WebViewClient() {
    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
        act.loadingSlots.add(slotId)
        act.slotErrors.remove(slotId)
        if (!url.isNullOrBlank()) act.slotUrls[slotId] = url
        act.refreshLoadUi()
    }

    override fun onPageFinished(view: WebView, url: String?) {
        act.loadingSlots.remove(slotId)
        if (!url.isNullOrBlank()) act.slotUrls[slotId] = url
        act.refreshLoadUi()
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        if (!url.isNullOrBlank()) {
            act.slotUrls[slotId] = url
            if (slotId == act.activeSlotId) act.refreshUrlBar()
        }
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError
    ) {
        if (request.isForMainFrame) {
            act.loadingSlots.remove(slotId)
            act.slotErrors[slotId] = error.description?.toString()
                ?: "kesalahan jaringan (${error.errorCode})"
            act.refreshLoadUi()
        }
    }

    /**
     * PERBAIKAN BUG v3: http/https SELALU tetap di dalam slot asal.
     * Versi lama melempar host non-internal ke browser sistem sehingga
     * user kehilangan sesi login slot (kasus Teddai membuka browser).
     * Buka eksternal hanya lewat bar alamat / tekan lama link.
     */
    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest
    ): Boolean = handleUrl(slotId, request.url)

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
        handleUrl(slotId, Uri.parse(url))

    private fun handleUrl(slotId: String, uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        return when (scheme) {
            "http", "https", "about" -> false // tetap di slot
            "blob", "data" -> {
                val slot = act.slots.firstOrNull { it.id == slotId }
                if (slot != null) {
                    act.startDownloadForUrl(slot, uri.toString(), null, null, null)
                }
                true
            }
            else -> act.openExternal(uri) // intent:, mailto:, tel:, whatsapp:, dll
        }
    }
}

internal class SlotChromeClient(private val act: MainActivity, private val slotId: String) : WebChromeClient() {
    override fun onProgressChanged(view: WebView, newProgress: Int) {
        if (slotId == act.activeSlotId && act.slotPageReady) {
            act.progressBar.progress = newProgress
            act.progressBar.visibility =
                if (newProgress in 1..99) View.VISIBLE else View.GONE
        }
    }

    /**
     * Popup target=_blank / window.open: URL popup diarahkan masuk ke
     * slot asal yang sama (profile sama), bukan browser sistem dan
     * bukan jendela lepas tanpa sesi.
     */
    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?
    ): Boolean {
        val slot = act.slots.firstOrNull { it.id == slotId } ?: return false
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        val popup = WebView(act)
        if (act.multiProfileSupported) {
            ProfileStore.getInstance().getOrCreateProfile(slot.profileName)
            WebViewCompat.setProfile(popup, slot.profileName)
        }
        popup.settings.javaScriptEnabled = true
        var routed = false // popup bisa memicu shouldOverride + onPageStarted sekaligus
        fun routeOnce(url: String) {
            if (routed) return
            routed = true
            routePopupUrl(slot, url)
            popup.stopLoading()
            popup.destroy()
        }
        popup.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                popupView: WebView,
                request: WebResourceRequest
            ): Boolean {
                routePopupUrl(slot, request.url.toString())
                popup.destroy()
                return true
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(
                popupView: WebView,
                url: String
            ): Boolean {
                routePopupUrl(slot, url)
                popup.destroy()
                return true
            }

            override fun onPageStarted(popupView: WebView, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank() && url != "about:blank") {
                    routePopupUrl(slot, url)
                    popup.stopLoading()
                    popup.destroy()
                }
            }
        }
        transport.webView = popup
        resultMsg.sendToTarget()
        return true
    }

    private fun routePopupUrl(slot: Slot, url: String) {
        if (url.isBlank() || url == "about:blank") return
        act.handler.post {
            when {
                url.startsWith("http://") || url.startsWith("https://") -> {
                    act.ensureWebView(slot).loadUrl(url)
                    act.openSlot(slot.id)
                }
                url.startsWith("blob:") || url.startsWith("data:") ->
                    act.startDownloadForUrl(slot, url, null, null, null)
                else -> act.openExternal(Uri.parse(url))
            }
        }
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams
    ): Boolean {
        act.filePathCallback?.onReceiveValue(null)
        act.filePathCallback = filePathCallback
        val intent = fileChooserParams.createIntent().apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        return try {
            @Suppress("DEPRECATION")
            act.startActivityForResult(intent, REQUEST_FILE_CHOOSER)
            true
        } catch (e: Exception) {
            act.filePathCallback = null
            Toast.makeText(
                act,
                act.t("Tidak bisa membuka pemilih file", "Cannot open file picker"),
                Toast.LENGTH_SHORT
            ).show()
            false
        }
    }
}

internal class SlotDownloadListener(private val act: MainActivity, private val slotId: String) : DownloadListener {
    override fun onDownloadStart(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        contentLength: Long
    ) {
        val slot = act.slots.firstOrNull { it.id == slotId } ?: return
        act.startDownloadForUrl(slot, url, userAgent, contentDisposition, mimeType)
    }
}

/**
 * Mode hemat RAM: bila tab hangat melebihi batas, tutup yang tertua
 * (cookie profile tetap). Slot yang baru dibuka & slot aktif tidak ditutup.
 */
internal fun MainActivity.enforceWarmLimit(keepSlotId: String) {
    val limit = store.maxWarmTabs
    if (limit <= 0) return
    while (webViews.size > limit) {
        val victimId = warmOrder.firstOrNull {
            it != keepSlotId && it != activeSlotId && webViews.containsKey(it)
        } ?: break
        val victim = slots.firstOrNull { it.id == victimId } ?: break
        closeWarmTab(victim, silent = true)
        toast(t(
            "Hemat RAM: tab ${victim.name} ditutup, cookie tetap tersimpan.",
            "RAM saver: ${victim.name} tab closed, cookies kept."
        ))
    }
}
