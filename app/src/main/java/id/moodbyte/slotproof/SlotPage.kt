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
    topBar.addView(smallButton("↻", t("Muat ulang slot aktif", "Reload active slot")) {
        activeWebView()?.reload()
    })
    page.addView(topBar)

    // Bar alamat: URL saat ini + salin + buka eksternal + home.
    val urlBar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(2), dp(6), dp(4))
    }
    urlBar.addView(smallButton("⌂", "Home muse.ai") {
        activeWebView()?.loadUrl(HOME_URL)
    })
    urlText = TextView(this).apply {
        text = HOME_URL
        textSize = 12f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.MIDDLE
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(48)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        contentDescription = t("Alamat halaman saat ini", "Current page address")
    }
    urlBar.addView(urlText)
    urlBar.addView(smallButton("⧉", t("Salin link", "Copy link")) {
        val url = activeWebView()?.url ?: slotUrls[activeSlotId] ?: HOME_URL
        copyToClipboard(url)
        toast(t("Link disalin", "Link copied"))
    })
    urlBar.addView(smallButton("↗", t("Buka di browser eksternal", "Open in external browser")) {
        val url = activeWebView()?.url ?: slotUrls[activeSlotId] ?: HOME_URL
        openExternal(Uri.parse(url))
    })
    page.addView(urlBar)

    val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    actionRow.addView(actionButton(t("Siaran", "Broadcast")) { showBroadcast() })
    actionRow.addView(actionButton("Talk") { showTalk() })
    actionRow.addView(actionButton("Approval") { showApprovals() })
    actionRow.addView(actionButton(t("Stok", "Stock")) { showKontenHubStock() })
    actionRow.addView(actionButton("Transfer") { showTransfer() })
    page.addView(actionRow)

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
    urlText.text = url
    val p = palette()
    urlText.setTextColor(p.fg)
    urlText.background = roundedBg(p.card, dp(24)).apply { setStroke(dp(1), p.border) }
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
            setPadding(dp(14), dp(6), dp(14), dp(6))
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
    tabRow.addView(Button(this).apply {
        text = "+ Slot"
        isAllCaps = false
        textSize = 14f
        minHeight = dp(48)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = roundedBg(p.card, dp(24)).apply { setStroke(dp(1), p.border) }
        setTextColor(p.fg)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
        setOnClickListener { showAddSlot() }
    })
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
