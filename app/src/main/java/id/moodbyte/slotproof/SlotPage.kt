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


/** Halaman slot: tab, bar alamat, indikator muat/error. */

internal fun MainActivity.buildSlotPage(): LinearLayout {
    val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    val topBar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(2))
    }
    topBar.addView(smallButton("←", t("Kembali ke Akun", "Back to Accounts")) {
        showPage(Page.AKUN)
    })
    val tabScroll = HorizontalScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        isHorizontalScrollBarEnabled = false
    }
    tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    tabScroll.addView(tabRow)
    topBar.addView(tabScroll)
    urlText = TextView(this).apply {
        text = "muse.ai"
        textSize = 11f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        contentDescription = t("Alamat halaman, ketuk untuk detail", "Page address, tap for details")
        setOnClickListener { showUrlSheet() }
    }
    topBar.addView(urlText)
    topBar.addView(smallButton("⋮", t("Menu slot", "Slot menu")) { showSlotMenu() })
    page.addView(topBar)

    progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        isIndeterminate = false
        visibility = View.GONE
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(3)
        )
    }
    page.addView(progressBar)

    errorText = TextView(this).apply {
        textSize = 13f
        setTextColor(Color.parseColor("#FF8A80"))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    errorBanner = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(6), dp(8), dp(6))
        setBackgroundColor(Color.parseColor("#2A1215"))
        visibility = View.GONE
        addView(errorText)
        addView(smallButton(t("Coba lagi", "Retry"), t("Coba muat ulang", "Reload")) {
            activeSlotId?.let { slotErrors.remove(it) }
            refreshLoadUi()
            activeWebView()?.reload()
        })
    }
    page.addView(errorBanner)

    container = FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        )
    }
    page.addView(container)
    page.visibility = View.GONE
    return page
}

internal fun MainActivity.refreshUrlBar() {
    if (!slotPageReady) return
    val url = activeWebView()?.url ?: activeSlotId?.let { slotUrls[it] } ?: HOME_URL
    urlText.text = try { Uri.parse(url).host ?: url } catch (e: Exception) { url }
    val p = palette()
    urlText.setTextColor(p.muted)
    urlText.background = roundedBg(Color.TRANSPARENT, dp(24))
}

internal fun MainActivity.refreshLoadUi() {
    if (!slotPageReady) return
    val id = activeSlotId
    progressBar.visibility =
        if (id != null && id in loadingSlots) View.VISIBLE else View.GONE
    val err = id?.let { slotErrors[it] }
    if (err.isNullOrBlank()) {
        errorBanner.visibility = View.GONE
    } else {
        errorText.text = t("Halaman gagal dimuat: ", "Page failed to load: ") + err
        errorBanner.visibility = View.VISIBLE
    }
    refreshUrlBar()
}

internal fun MainActivity.rebuildTabs() {
    if (!slotPageReady) return
    val p = palette()
    tabRow.removeAllViews()
    slots.forEach { slot ->
        val active = slot.id == activeSlotId
        val button = Button(this).apply {
            text = statusDot(slot.id) + slot.name
            isAllCaps = false
            textSize = 14f
            maxLines = 1
            minHeight = dp(48)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(12), dp(4), dp(12), dp(4))
            if (active) {
                typeface = Typeface.DEFAULT_BOLD
                background = roundedBg(parseColorSafe(slot.colorHex), dp(24))
                setTextColor(Color.BLACK)
            } else {
                background = roundedBg(p.card, dp(24)).apply { setStroke(dp(1), p.border) }
                setTextColor(parseColorSafe(slot.colorHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
            setOnClickListener { openSlot(slot.id) }
            setOnLongClickListener {
                showSlotActions(slot)
                true
            }
        }
        tabRow.addView(button)
    }

}


/** Menu slot: semua aksi yang dulu jadi baris tombol permanen. */
internal fun MainActivity.showSlotMenu() {
    val items = arrayOf(
        t("Siaran", "Broadcast"), "Muse Talk", "Approval",
        t("Stok Konten", "Content Stock"), "Transfer",
        t("Muat ulang", "Reload"), t("Alamat halaman", "Page address"),
        t("Tambah slot", "Add slot")
    )
    AlertDialog.Builder(this)
        .setTitle(slots.firstOrNull { it.id == activeSlotId }?.name ?: "MetaMuse")
        .setItems(items) { _, which ->
            when (which) {
                0 -> showBroadcast()
                1 -> showTalk()
                2 -> showApprovals()
                3 -> showKontenHubStock()
                4 -> showTransfer()
                5 -> activeWebView()?.reload()
                6 -> showUrlSheet()
                7 -> showAddSlot()
            }
        }
        .show()
}

/** Detail alamat: URL penuh, salin, eksternal, home, reload. */
internal fun MainActivity.showUrlSheet() {
    val url = activeWebView()?.url ?: activeSlotId?.let { slotUrls[it] } ?: HOME_URL
    val items = arrayOf(
        t("Salin link", "Copy link"),
        t("Buka di browser eksternal", "Open in external browser"),
        "Home muse.ai",
        t("Muat ulang", "Reload")
    )
    AlertDialog.Builder(this)
        .setTitle(t("Alamat halaman", "Page address"))
        .setMessage(url)
        .setItems(items) { _, which ->
            when (which) {
                0 -> { copyToClipboard(url); toast(t("Link disalin", "Link copied")) }
                1 -> openExternal(Uri.parse(url))
                2 -> activeWebView()?.loadUrl(HOME_URL)
                3 -> activeWebView()?.reload()
            }
        }
        .setNegativeButton(t("Tutup", "Close"), null)
        .show()
}

internal fun MainActivity.showSlot(slotId: String) {
    val slot = slots.firstOrNull { it.id == slotId } ?: return
    ensureWebView(slot)
    activeSlotId = slotId
    store.activeSlotId = slotId
    webViews.forEach { (id, webView) ->
        webView.visibility = if (id == slotId) View.VISIBLE else View.GONE
        // SENGAJA tidak onPause(): itu membekukan timer JS slot background,
        // broadcast/monitor/Talk ke slot non-aktif akan mati. GONE cukup
        // menghentikan render; sesi + JS tetap hidup.
        if (id == slotId) webView.onResume()
    }
    applyProxyForSlot(slot)
    rebuildTabs()
    refreshLoadUi()
}

internal fun MainActivity.activeWebView(): WebView? = activeSlotId?.let { webViews[it] }

// ---------- WebView per slot ----------
