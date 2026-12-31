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


/**
 * MetaMuse v3.1 (nama tampil baru; applicationId/package tetap
 * id.moodbyte.slotproof supaya update menimpa instalasi lama dan sesi
 * slot tidak hilang). Shell + navigasi saja; halaman/fitur di file
 * terpisah per tanggung jawab (DashboardPage, MonitorPage/Engine,
 * SessionPage, SettingsPage, SlotPage, SlotWebViewFactory,
 * DownloadEngine, AutoApproveEngine, ProxyUi, BroadcastTalk,
 * ApprovalsStockTransfer, SlotManager, UiTheme).
 * Tanpa auto-login, tanpa simpan password; user login sendiri di tiap slot.
 */
class MainActivity : Activity() {

    internal lateinit var store: SlotStore
    internal val slots = mutableListOf<Slot>()
    internal val webViews = linkedMapOf<String, WebView>()
    internal var activeSlotId: String? = null
    internal var multiProfileSupported = false
    internal var currentPage = Page.AKUN
    internal lateinit var rootLayout: LinearLayout
    internal lateinit var contentFrame: FrameLayout
    internal lateinit var bottomNav: LinearLayout
    internal lateinit var slotPage: LinearLayout
    internal lateinit var tabRow: LinearLayout
    internal lateinit var container: FrameLayout
    internal lateinit var urlText: TextView
    internal lateinit var progressBar: ProgressBar
    internal lateinit var errorBanner: LinearLayout
    internal lateinit var errorText: TextView
    internal var slotPageReady = false
    internal val loadingSlots = mutableSetOf<String>()
    internal val slotErrors = mutableMapOf<String, String>()
    internal val slotUrls = mutableMapOf<String, String>()
    internal var filePathCallback: ValueCallback<Array<Uri>>? = null
    internal val handler = Handler(Looper.getMainLooper())

    // State bersama + penjaga race (semua diakses dari main thread kecuali
    // yang ditandai; set/map bersama download dijaga synchronized di bridge).
    internal var destroyed = false
    internal var slotSearchQuery = ""
    internal val warmOrder = mutableListOf<String>() // tertua dulu, untuk hemat RAM
    internal val slotStatus = mutableMapOf<String, SlotStatus>()
    internal var monitorRunning = false
    internal var talkCancelled = false
    internal var talkRunning = false
    internal var broadcastRunning = false
    internal var skillFromId: String? = null
    internal var skillToId: String? = null
    // Pool unduhan terbatas (2): klik unduh beruntun tidak membuat thread tak terbatas.
    internal val downloadExecutor = java.util.concurrent.Executors.newFixedThreadPool(2)
    internal val approvalScanInFlight = mutableSetOf<String>()
    internal val approvalClickInFlight = mutableSetOf<String>()
    internal val recentlyAutoApproved = mutableMapOf<String, Long>()
    internal val hardGuardWords = listOf(
        "bayar", "pembayaran", "payment", "checkout", "pay now", "purchase",
        "beli", "harga", "price", "top up", "topup", "berlangganan", "subscribe",
        "transfer dana", "transfer uang", "kirim uang", "send money", "wallet",
        "hapus", "delete", "remove file", "wipe", "format disk", "permanen",
        "permanent", "password", "kata sandi", "otp", "kode verifikasi",
        "verification code", "kode otp", "pin", "login", "sign in", "masuk akun"
    )
    internal val monitorRunnable = object : Runnable {
        override fun run() {
            if (destroyed || !monitorRunning) return
            pollSlotStatus()
            handler.postDelayed(this, 5000)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SlotStore(this)
        slots.addAll(store.load())
        multiProfileSupported =
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        activeSlotId = slots.firstOrNull { it.id == store.activeSlotId }?.id
            ?: slots.firstOrNull()?.id

        rootLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        slotPage = buildSlotPage()
        slotPageReady = true
        contentFrame.addView(slotPage)
        rootLayout.addView(contentFrame)
        bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(68)
            )
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        rootLayout.addView(bottomNav)
        setContentView(rootLayout)
        applyKeyboardInsets(rootLayout)
        applyTheme()

        // Slot dibuat hangat di awal (aktif dulu) supaya sesi/JS hidup dan
        // pindah tab tidak reload; mode hemat RAM membatasi jumlahnya.
        // Slot non-aktif GONE: tidak dirender, hemat UI.
        val warmLimit = store.maxWarmTabs
        slots.sortedByDescending { it.id == activeSlotId }
            .take(if (warmLimit > 0) warmLimit else slots.size)
            .forEach { ensureWebView(it) }
        rebuildTabs()
        showPage(Page.AKUN)

        if (store.keepAliveEnabled) {
            KeepAliveService.start(this, slots.size)
        }
        slots.firstOrNull { it.id == activeSlotId }?.let { applyProxyForSlot(it) }
        requestNotificationPermissionIfNeeded()
        handleDeepLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    /** Deep-link notifikasi slot selesai/butuh perhatian -> buka slot itu. */
    internal fun handleDeepLink(intent: Intent?) {
        val slotId = intent?.getStringExtra("slot_id") ?: return
        if (slots.none { it.id == slotId }) return
        handler.post { if (!destroyed) openSlot(slotId) }
    }

    override fun onResume() {
        super.onResume()
        startMonitor()
    }

    override fun onPause() {
        stopMonitor()
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (currentPage == Page.SLOT) {
            val webView = activeWebView()
            if (webView != null && webView.canGoBack()) {
                webView.goBack()
            } else {
                showPage(Page.AKUN)
            }
        } else if (currentPage != Page.AKUN) {
            showPage(Page.AKUN)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        destroyed = true // callback async sesudah ini wajib berhenti menyentuh UI
        talkCancelled = true
        stopMonitor()
        handler.removeCallbacksAndMessages(null)
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        downloadExecutor.shutdown()
        webViews.values.forEach { it.stopLoading(); it.destroy() }
        webViews.clear()
        warmOrder.clear()
        super.onDestroy()
    }

    // ---------- Kerangka halaman ----------

    internal fun applyTheme() {
        val p = palette()
        rootLayout.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, p.bgColors
        )
        rebuildBottomNav()
        // Halaman non-slot dibangun ulang saat ditampilkan; slot page diwarnai ulang.
        slotPage.setBackgroundColor(Color.TRANSPARENT)
        urlText.setTextColor(p.fg)
        rebuildTabs()
        refreshLoadUi()
    }

    internal fun showPage(page: Page) {
        currentPage = page
        // Hapus halaman non-slot lama; slotPage tetap terpasang supaya WebView
        // tidak dihancurkan/dibangun ulang saat pindah halaman.
        val toRemove = mutableListOf<View>()
        for (i in 0 until contentFrame.childCount) {
            val child = contentFrame.getChildAt(i)
            if (child !== slotPage) toRemove.add(child)
        }
        toRemove.forEach { contentFrame.removeView(it) }
        slotPage.visibility = if (page == Page.SLOT) View.VISIBLE else View.GONE
        if (page != Page.SLOT) {
            val view = when (page) {
                Page.AKUN -> buildAkunPage()
                Page.MONITOR -> buildMonitorPage()
                Page.SESI -> buildSesiPage()
                Page.PENGATURAN -> buildPengaturanPage()
                Page.SLOT -> slotPage
            }
            view.alpha = 0f
            contentFrame.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            view.animate().alpha(1f).setDuration(160).start()
        } else {
            slotPage.alpha = 0f
            slotPage.animate().alpha(1f).setDuration(160).start()
            refreshUrlBar()
        }
        // Bottom nav hanya di dashboard; halaman slot full untuk chat.
        bottomNav.visibility = if (page == Page.SLOT) View.GONE else View.VISIBLE
        rebuildBottomNav()
    }

    internal fun rebuildBottomNav() {
        if (!::bottomNav.isInitialized) return
        val p = palette()
        bottomNav.removeAllViews()
        bottomNav.background = roundedBg(p.card, dp(28)).apply {
            setStroke(dp(1), p.border)
        }
        val items = listOf(
            Page.AKUN to ("◉" to t("Akun", "Accounts")),
            Page.MONITOR to ("∿" to t("Monitor", "Monitor")),
            Page.SESI to ("▦" to t("Sesi", "Sessions")),
            Page.PENGATURAN to ("⚙" to t("Pengaturan", "Settings"))
        )
        items.forEach { (page, pair) ->
            val selected = currentPage == page ||
                (page == Page.AKUN && currentPage == Page.SLOT)
            val button = Button(this).apply {
                text = pair.first + "\n" + pair.second
                isAllCaps = false
                textSize = 11f
                maxLines = 2
                gravity = Gravity.CENTER
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(52)
                setPadding(dp(2), dp(4), dp(2), dp(4))
                if (selected) {
                    background = roundedBg(Color.WHITE, dp(24))
                    setTextColor(Color.parseColor("#14141A"))
                    typeface = Typeface.DEFAULT_BOLD
                } else {
                    background = roundedBg(Color.TRANSPARENT, dp(24))
                    setTextColor(p.fg)
                }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                contentDescription = pair.second
                setOnClickListener { showPage(page) }
            }
            bottomNav.addView(button)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_FILE_CHOOSER) {
            val callback = filePathCallback
            filePathCallback = null
            if (callback == null) return
            val uris: Array<Uri>? = if (resultCode == RESULT_OK && data != null) {
                val clip = data.clipData
                when {
                    clip != null -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                    data.data != null -> arrayOf(data.data!!)
                    else -> null
                }
            } else {
                null
            }
            callback.onReceiveValue(uris)
        } else if (requestCode == REQUEST_SKILL_FILE) {
            handleSkillFileResult(resultCode, data)
        } else if (requestCode == REQUEST_BACKUP_EXPORT ||
            requestCode == REQUEST_BACKUP_IMPORT
        ) {
            handleBackupResult(requestCode, resultCode, data)
        }
    }

    // ---------- Unduhan (slot asal, cookie + Referer, blob/data) ----------


}

internal const val HOME_URL = "https://muse.ai"
internal const val REQUEST_FILE_CHOOSER = 1001
internal const val REQUEST_SKILL_FILE = 1004
internal const val REQUEST_NOTIFICATIONS = 1002
internal const val REQUEST_STORAGE = 1003
internal const val REQUEST_BACKUP_EXPORT = 1005
internal const val REQUEST_BACKUP_IMPORT = 1006

internal enum class Page { AKUN, MONITOR, SESI, PENGATURAN, SLOT }
internal enum class SlotStatus { UNKNOWN, IDLE, BUSY }
