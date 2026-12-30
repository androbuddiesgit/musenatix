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
 * Musenatix v3.0: dashboard Akun/Monitor/Sesi/Pengaturan + slot multi-akun Muse.
 * Tiap slot = WebView dengan Profile AndroidX WebKit terpisah (sesi terisolasi).
 * Link http/https tetap di dalam slot asal (sesi login tidak hilang); popup
 * target=_blank diarahkan ke slot yang sama; unduhan memakai cookie slot asal
 * termasuk blob:/data: lewat bridge. Auto Approve per kategori+slot, default
 * mati, pagar keras pembayaran/hapus data/password/OTP tidak bisa diaktifkan.
 * Tanpa auto-login, tanpa simpan password; user login sendiri di tiap slot.
 */
class MainActivity : Activity() {

    private lateinit var store: SlotStore
    private val slots = mutableListOf<Slot>()
    private val webViews = linkedMapOf<String, WebView>() // slotId -> WebView hangat
    private var activeSlotId: String? = null
    private var multiProfileSupported = false

    private enum class Page { AKUN, MONITOR, SESI, PENGATURAN, SLOT }
    private var currentPage = Page.AKUN

    private lateinit var rootLayout: LinearLayout
    private lateinit var contentFrame: FrameLayout
    private lateinit var bottomNav: LinearLayout
    private lateinit var slotPage: LinearLayout
    private lateinit var tabRow: LinearLayout
    private lateinit var container: FrameLayout
    private lateinit var urlText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorBanner: LinearLayout
    private lateinit var errorText: TextView
    private val loadingSlots = mutableSetOf<String>()
    private val slotErrors = mutableMapOf<String, String>()
    private val slotUrls = mutableMapOf<String, String>()

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val handler = Handler(Looper.getMainLooper())

    // ---------- Palet tema/wallpaper ----------

    private data class Palette(
        val bgColors: IntArray,
        val card: Int,
        val cardSolid: Int,
        val fg: Int,
        val muted: Int,
        val accent: Int,
        val onAccent: Int,
        val border: Int
    )

    private fun palette(): Palette {
        val dark = store.darkMode
        val accent = when (store.themeName) {
            "obsidian" -> Color.parseColor("#FFD60A")
            "smooth" -> Color.parseColor("#4CC9F0")
            else -> Color.parseColor("#8B5CF6")
        }
        val bg = wallpaperColors(store.wallpaper, dark)
        return if (dark) Palette(
            bgColors = bg,
            card = Color.argb(46, 255, 255, 255),
            cardSolid = Color.parseColor("#1C1C22"),
            fg = Color.WHITE,
            muted = Color.parseColor("#C9C9D4"),
            accent = accent,
            onAccent = Color.WHITE,
            border = Color.argb(70, 255, 255, 255)
        ) else Palette(
            bgColors = bg,
            card = Color.argb(200, 255, 255, 255),
            cardSolid = Color.WHITE,
            fg = Color.parseColor("#14141A"),
            muted = Color.parseColor("#44444F"),
            accent = accent,
            onAccent = Color.WHITE,
            border = Color.argb(60, 0, 0, 0)
        )
    }

    private fun wallpaperColors(name: String, dark: Boolean): IntArray {
        val pair = when (name) {
            "fajar" -> "#2B1B4D" to "#B3541E"
            "sirkuit" -> "#050510" to "#0E3A5D"
            "sutra" -> "#1B1035" to "#5B2A86"
            "bulan" -> "#070B1E" to "#1D2B53"
            "kota" -> "#0A0A18" to "#123B4F"
            "prisma" -> "#120826" to "#0B4F4A"
            "obsidian" -> "#000000" to "#171717"
            "smooth" -> "#101418" to "#1B2733"
            else -> "#1E1040" to "#063B3F" // aurora
        }
        return if (dark) {
            intArrayOf(Color.parseColor(pair.first), Color.parseColor(pair.second), Color.parseColor(pair.first))
        } else {
            intArrayOf(Color.parseColor("#F2F0FA"), Color.parseColor("#E3EEF5"), Color.parseColor("#F7F3EA"))
        }
    }

    private val wallpaperChoices = listOf(
        "aurora" to ("Aurora" to "Aurora"),
        "fajar" to ("Fajar Tenang" to "Calm Dawn"),
        "sirkuit" to ("Sirkuit Neon" to "Neon Circuit"),
        "sutra" to ("Sutra" to "Silk"),
        "bulan" to ("Bulan" to "Moon"),
        "kota" to ("Kota Malam" to "Night City"),
        "prisma" to ("Prisma" to "Prism"),
        "obsidian" to ("Obsidian" to "Obsidian"),
        "smooth" to ("Smooth" to "Smooth")
    )

    private fun t(id: String, en: String): String = if (store.language == "en") en else id

    // ---------- Lifecycle ----------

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

        // Semua slot dibuat hangat di awal supaya sesi/JS hidup dan pindah tab
        // tidak reload. Slot non-aktif GONE: tidak dirender, hemat UI.
        slots.forEach { ensureWebView(it) }
        rebuildTabs()
        showPage(Page.AKUN)

        if (store.keepAliveEnabled) {
            KeepAliveService.start(this, slots.size)
        }
        slots.firstOrNull { it.id == activeSlotId }?.let { applyProxyForSlot(it) }
        requestNotificationPermissionIfNeeded()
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
        talkCancelled = true
        stopMonitor()
        handler.removeCallbacksAndMessages(null)
        webViews.values.forEach { it.destroy() }
        webViews.clear()
        super.onDestroy()
    }

    // ---------- Kerangka halaman ----------

    private fun applyTheme() {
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

    private fun showPage(page: Page) {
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
        rebuildBottomNav()
    }

    private fun rebuildBottomNav() {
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

    private fun pageScroll(content: LinearLayout): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        addView(content)
    }

    private fun pageColumn(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(24))
    }

    private fun pageTitle(title: String, subtitle: String): LinearLayout {
        val p = palette()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 26f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.fg)
                letterSpacing = 0.04f
            })
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                textSize = 12f
                setTextColor(p.muted)
                letterSpacing = 0.12f
                setPadding(0, dp(2), 0, dp(14))
            })
        }
    }

    private fun card(): LinearLayout {
        val p = palette()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(p.card, dp(20)).apply { setStroke(dp(1), p.border) }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, dp(6)) }
        }
    }

    private fun cardTitle(text: String): TextView {
        val p = palette()
        return TextView(this).apply {
            this.text = text
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.fg)
            setPadding(0, 0, 0, dp(6))
        }
    }

    private fun bodyText(text: String, size: Float = 13f): TextView {
        val p = palette()
        return TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(p.muted)
            setLineSpacing(0f, 1.25f)
        }
    }

    private fun primaryButton(label: String, onClick: () -> Unit): Button {
        val p = palette()
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(52)
            minWidth = 0
            minimumWidth = 0
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#14141A"))
            background = roundedBg(Color.WHITE, dp(28))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            setOnClickListener { onClick() }
        }
    }

    private fun ghostButton(label: String, onClick: () -> Unit): Button {
        val p = palette()
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            minHeight = dp(52)
            minWidth = 0
            minimumWidth = 0
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(p.fg)
            background = roundedBg(p.card, dp(28)).apply { setStroke(dp(1), p.border) }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            setOnClickListener { onClick() }
        }
    }

    private fun fullButton(label: String, onClick: () -> Unit): Button =
        ghostButton(label, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }

    // ---------- Halaman Akun ----------

    private fun buildAkunPage(): View {
        val p = palette()
        val col = pageColumn()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@MainActivity).apply {
                    text = "MUSENATIX"
                    textSize = 28f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(p.fg)
                    letterSpacing = 0.03f
                })
                addView(TextView(this@MainActivity).apply {
                    text = t("SEMUA AKUNMU, SATU TEMPAT", "ALL YOUR ACCOUNTS, ONE PLACE")
                    textSize = 11f
                    setTextColor(p.muted)
                    letterSpacing = 0.14f
                })
            })
            addView(TextView(this@MainActivity).apply {
                text = "v3.0"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.onAccent)
                background = roundedBg(p.accent, dp(16))
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
        }
        col.addView(header)
        col.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, dp(14))
        })

        if (!multiProfileSupported) {
            val warn = card()
            warn.addView(bodyText(
                t(
                    "PERINGATAN: HP ini tidak mendukung sesi terpisah — semua slot berbagi cookie/login yang sama!",
                    "WARNING: this phone does not support separate sessions — all slots share the same cookies/login!"
                )
            ))
            col.addView(warn)
        } else {
            col.addView(bodyText(t("Sesi tiap slot terpisah", "Each slot session is separate"), 12f))
        }

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(primaryButton("▶  Broadcast") { showBroadcast() })
        actionRow.addView(ghostButton("🔒  Muse Talk") { showTalk() })
        col.addView(actionRow)

        // Kartu akun: grid 2 kolom atau list, sesuai pengaturan.
        if (store.gridMode) {
            var row: LinearLayout? = null
            val items: List<Slot?> = slots + listOf(null) // null = kartu tambah
            items.forEachIndexed { index, slot ->
                if (index % 2 == 0) {
                    row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    col.addView(row)
                }
                val cell = if (slot == null) addAccountCard() else accountCard(slot)
                cell.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                row?.addView(cell)
            }
            if (items.size % 2 == 1) {
                row?.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
        } else {
            slots.forEach { slot ->
                val cell = accountCard(slot)
                cell.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(4)) }
                col.addView(cell)
            }
            val add = addAccountCard()
            add.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
            col.addView(add)
        }

        col.addView(bodyText(
            t(
                "Ketuk kartu untuk membuka slot. Tahan kartu untuk kelola (nama, warna, hapus data, hapus slot).",
                "Tap a card to open the slot. Long-press a card to manage it."
            ), 12f
        ).apply { setPadding(0, dp(10), 0, 0) })
        return pageScroll(col)
    }

    private fun accountCard(slot: Slot): LinearLayout {
        val p = palette()
        val warm = webViews.containsKey(slot.id)
        val cardView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(p.card, dp(20)).apply { setStroke(dp(1), p.border) }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            minimumHeight = dp(132)
            isClickable = true
            isFocusable = true
            contentDescription = slot.name
            setOnClickListener { openSlot(slot.id) }
            setOnLongClickListener {
                showSlotActions(slot)
                true
            }
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = slot.name.take(1).uppercase()
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(Color.BLACK)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(parseColorSafe(slot.colorHex))
                }
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            })
            addView(TextView(this@MainActivity).apply {
                text = statusDot(slot.id).trim()
                textSize = 14f
                setPadding(dp(8), 0, 0, 0)
            })
        }
        cardView.addView(topRow)
        cardView.addView(TextView(this).apply {
            text = slot.name
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.fg)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(10), 0, dp(2))
        })
        cardView.addView(bodyText(
            (if (warm) t("Tab hangat", "Warm tab") else t("Tab tertutup", "Tab closed")) +
                " • " + store.sentCount(slot.id) + " " + t("pesan", "sent"),
            12f
        ))
        return cardView
    }

    private fun addAccountCard(): LinearLayout {
        val p = palette()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedBg(p.card, dp(20)).apply { setStroke(dp(1), p.border) }
            setPadding(dp(14), dp(14), dp(14), dp(14))
            minimumHeight = dp(132)
            isClickable = true
            isFocusable = true
            contentDescription = t("Tambahkan Akun", "Add Account")
            addView(TextView(this@MainActivity).apply {
                text = "+"
                textSize = 30f
                gravity = Gravity.CENTER
                setTextColor(p.fg)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(2), p.border)
                }
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            })
            addView(TextView(this@MainActivity).apply {
                text = t("Tambahkan Akun", "Add Account")
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.fg)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            })
            setOnClickListener { showAddSlot() }
        }
    }

    private fun openSlot(slotId: String) {
        val slot = slots.firstOrNull { it.id == slotId } ?: return
        ensureWebView(slot)
        store.totalOpened = store.totalOpened + 1
        store.recordActivity()
        showSlot(slotId)
        showPage(Page.SLOT)
    }

    // ---------- Halaman Monitor ----------

    private fun buildMonitorPage(): View {
        val p = palette()
        val col = pageColumn()
        col.addView(pageTitle(
            t("MONITOR", "MONITOR"),
            t("AKUN TERTAUT DI PERANGKAT INI", "ACCOUNTS LINKED ON THIS DEVICE")
        ))

        val warmCount = slots.count { webViews.containsKey(it.id) }
        val summary = card()
        val summaryHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cardTitle(t("Ringkasan Sesi", "Session Summary")).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val weekCount = activityLast7Days().sum()
            addView(TextView(this@MainActivity).apply {
                text = "$weekCount " + t("aktivitas minggu ini", "activities this week")
                textSize = 11f
                setTextColor(p.muted)
                background = roundedBg(p.card, dp(14)).apply { setStroke(dp(1), p.border) }
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
        }
        summary.addView(summaryHead)
        val statsRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        statsRow1.addView(statBox(t("Profil", "Profiles"), "${slots.size} " + t("Akun", "Accounts")))
        statsRow1.addView(statBox(t("Login hangat", "Warm logins"), "$warmCount/${slots.size}"))
        summary.addView(statsRow1)
        val statsRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        statsRow2.addView(statBox(t("Tab Hangat", "Warm Tabs"), "$warmCount Warm"))
        statsRow2.addView(statBox(t("Total Dibuka", "Total Opened"), "${store.totalOpened}x"))
        summary.addView(statsRow2)

        summary.addView(cardTitle(t("Aktivitas Sesi 7 Hari", "7-Day Session Activity")).apply {
            setPadding(0, dp(14), 0, dp(8))
        })
        summary.addView(activityChart())
        col.addView(summary)

        // Auto Approve sungguhan: per slot + per kategori, default mati.
        val aaCard = card()
        aaCard.addView(cardTitle("🔒 " + t("Mode Auto Approve", "Auto Approve Mode")))
        aaCard.addView(bodyText(t(
            "Setujui kartu izin Muse otomatis hanya untuk kategori yang kamu nyalakan per slot. " +
                "Pagar keras yang TIDAK bisa diaktifkan: pembayaran, hapus data, password, dan OTP — " +
                "kartu yang mengandung kata-kata itu tidak pernah disetujui otomatis. " +
                "Kategori tidak jelas juga tidak pernah disetujui otomatis. Default semua mati.",
            "Automatically approve Muse permission cards only for categories you enable per slot. " +
                "Hard guard that can NEVER be enabled: payments, data deletion, passwords, and OTP. " +
                "Unclear categories are never auto-approved. Everything is off by default."
        )))
        slots.forEach { slot ->
            aaCard.addView(TextView(this).apply {
                text = statusDot(slot.id) + slot.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(parseColorSafe(slot.colorHex))
                setPadding(0, dp(12), 0, dp(2))
            })
            AutoApproveCategories.all.forEach { (cat, _) ->
                aaCard.addView(Switch(this).apply {
                    text = AutoApproveCategories.label(cat, store.language == "en")
                    setTextColor(p.fg)
                    textSize = 14f
                    minHeight = dp(48)
                    isChecked = store.autoApproveEnabled(slot.id, cat)
                    setOnCheckedChangeListener { _, checked ->
                        store.setAutoApprove(slot.id, cat, checked)
                    }
                })
            }
        }
        val aaButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        aaButtons.addView(ghostButton(t("Matikan Semua", "Disable All")) {
            store.disableAllAutoApprove(slots.map { it.id })
            toast(t("Semua Auto Approve dimatikan", "All Auto Approve disabled"))
            showPage(Page.MONITOR)
        })
        aaButtons.addView(ghostButton(t("Log Auto Approve", "Auto Approve Log")) {
            showAutoApproveLog()
        })
        aaCard.addView(aaButtons)
        col.addView(aaCard)

        val notifCard = card()
        notifCard.addView(Switch(this).apply {
            text = t("Notifikasi pesan akun", "Account message notifications")
            setTextColor(p.fg)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(48)
            isChecked = store.notifySlotDone
            setOnCheckedChangeListener { _, checked ->
                store.notifySlotDone = checked
                if (checked) requestNotificationPermissionIfNeeded()
            }
        })
        notifCard.addView(bodyText(t(
            "Suara bawaan HP saat slot selesai bekerja / butuh perhatian (tab hangat).",
            "Default phone sound when a warm slot finishes / needs attention."
        )))
        col.addView(notifCard)

        val dlCard = card()
        dlCard.addView(cardTitle(t("Log Unduhan", "Download Log")))
        dlCard.addView(bodyText(t(
            "Riwayat unduhan dari semua akun, lengkap dengan sebab gagalnya. " +
                "Ketuk entri untuk salin link langsung, buka eksternal, atau coba lagi.",
            "Download history from all accounts, with failure reasons. " +
                "Tap an entry to copy the direct link, open externally, or retry."
        )))
        dlCard.addView(fullButton(t("Buka Log Unduhan ›", "Open Download Log ›")) {
            showDownloadLog()
        })
        col.addView(dlCard)

        val statsCard = card()
        statsCard.addView(cardTitle(t("Statistik lokal", "Local statistics")))
        val perSlot = slots.joinToString("\n") {
            "• ${it.name}: ${store.sentCount(it.id)} " + t("pesan terkirim", "messages sent")
        }
        statsCard.addView(bodyText(
            "Broadcast: ${store.broadcastCount} • " +
                t("Diskusi selesai", "Discussions done") + ": ${store.discussionCount}\n" + perSlot
        ))
        col.addView(statsCard)

        if (slots.isEmpty()) {
            col.addView(bodyText(t(
                "Belum ada akun tertaut. Tambahkan akun dulu dari halaman utama.",
                "No linked accounts yet. Add an account from the home page."
            )))
        }
        return pageScroll(col)
    }

    private fun statBox(label: String, value: String): LinearLayout {
        val p = palette()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(p.card, dp(16)).apply { setStroke(dp(1), p.border) }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 12f
                setTextColor(p.muted)
            })
            addView(TextView(this@MainActivity).apply {
                text = value
                textSize = 19f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.fg)
            })
        }
    }

    /** Jumlah aktivitas per hari, 7 hari terakhir (indeks 0 = 6 hari lalu). */
    private fun activityLast7Days(): List<Int> {
        val counts = MutableList(7) { 0 }
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis
        val dayMs = 24L * 60 * 60 * 1000
        store.activityTimestamps().forEach { ts ->
            val diffDays = ((todayStart - ts) / dayMs).toInt()
            val index = when {
                ts >= todayStart -> 6
                diffDays in 0..5 -> 5 - diffDays
                else -> -1
            }
            if (index in 0..6) counts[index]++
        }
        return counts
    }

    private fun activityChart(): LinearLayout {
        val p = palette()
        val counts = activityLast7Days()
        val max = maxOf(1, counts.maxOrNull() ?: 1)
        val dayNames = if (store.language == "en") {
            listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        } else {
            listOf("Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab")
        }
        val todayDow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) // 1=Minggu
        val chart = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        counts.forEachIndexed { index, count ->
            val dow = ((todayDow - 1 - (6 - index)) % 7 + 7) % 7
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@MainActivity).apply {
                    text = count.toString()
                    textSize = 11f
                    setTextColor(p.muted)
                    gravity = Gravity.CENTER
                })
                val barHeight = dp(6) + (dp(54) * count / max)
                addView(View(this@MainActivity).apply {
                    background = roundedBg(p.accent, dp(6))
                    layoutParams = LinearLayout.LayoutParams(dp(18), barHeight)
                        .apply { setMargins(0, dp(4), 0, dp(4)) }
                })
                addView(TextView(this@MainActivity).apply {
                    text = dayNames[dow]
                    textSize = 11f
                    setTextColor(p.muted)
                    gravity = Gravity.CENTER
                })
            }
            chart.addView(column)
        }
        return chart
    }

    private fun showAutoApproveLog() {
        val entries = store.autoApproveLog().reversed()
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        val text = if (entries.isEmpty()) {
            t("Belum ada auto-approve tercatat.", "No auto-approvals recorded yet.")
        } else {
            entries.joinToString("\n\n") { e ->
                "${fmt.format(Date(e.timeMs))} • ${e.slotName} • " +
                    AutoApproveCategories.label(e.category, store.language == "en") +
                    "\n${e.summary}"
            }
        }
        val view = TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle(t("Log Auto Approve", "Auto Approve Log"))
            .setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton(t("Tutup", "Close"), null)
            .show()
    }

    private fun showDownloadLog() {
        val entries = store.downloadLog().reversed()
        if (entries.isEmpty()) {
            toast(t("Log unduhan kosong.", "Download log is empty."))
            return
        }
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        val labels = entries.map { e ->
            val icon = when (e.status) {
                "Selesai" -> "✓"
                "Gagal" -> "✗"
                else -> "…"
            }
            "$icon ${e.fileName}\n${fmt.format(Date(e.timeMs))} • ${e.slotName} • ${e.status}" +
                if (e.reason.isNotBlank()) "\n${e.reason}" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(t("Log Unduhan", "Download Log"))
            .setItems(labels) { _, which -> showDownloadEntryActions(entries[which]) }
            .setNegativeButton(t("Tutup", "Close"), null)
            .show()
    }

    private fun showDownloadEntryActions(entry: DownloadEntry) {
        val isHttp = entry.url.startsWith("http://") || entry.url.startsWith("https://")
        val actions = mutableListOf<String>()
        if (isHttp) {
            actions.add(t("Salin link langsung", "Copy direct link"))
            actions.add(t("Buka di browser eksternal", "Open in external browser"))
            actions.add(t("Coba unduh lagi", "Retry download"))
        } else {
            actions.add(t("Link blob/data tidak bisa disalin — unduh ulang dari slotnya",
                "Blob/data links cannot be copied — download again from its slot"))
        }
        AlertDialog.Builder(this)
            .setTitle(entry.fileName)
            .setMessage(
                "${entry.slotName} • ${entry.status}" +
                    (if (entry.reason.isNotBlank()) "\n${entry.reason}" else "") +
                    (if (isHttp) "\n${entry.url}" else "")
            )
            .setItems(actions.toTypedArray()) { _, which ->
                if (!isHttp) return@setItems
                when (which) {
                    0 -> {
                        copyToClipboard(entry.url)
                        toast(t("Link langsung disalin", "Direct link copied"))
                    }
                    1 -> openExternal(Uri.parse(entry.url))
                    2 -> {
                        val slot = slots.firstOrNull { it.name == entry.slotName }
                            ?: slots.firstOrNull { it.id == activeSlotId }
                        if (slot != null) {
                            startHttpDownload(
                                slot, entry.url, null, null, null,
                                webViews[slot.id]?.url
                            )
                        }
                    }
                }
            }
            .setNegativeButton(t("Tutup", "Close"), null)
            .show()
    }

    // ---------- Halaman Sesi ----------

    private fun buildSesiPage(): View {
        val p = palette()
        val col = pageColumn()
        col.addView(pageTitle(
            t("SESI", "SESSIONS"),
            t("TAB HANGAT & COOKIE LOGIN", "WARM TABS & LOGIN COOKIES")
        ))

        val warmCard = card()
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cardTitle(t("Sesi & Memori", "Sessions & Memory")).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = "● LIVE"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#4ADE80"))
                background = roundedBg(p.card, dp(14)).apply { setStroke(dp(1), p.border) }
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
        }
        warmCard.addView(headRow)
        warmCard.addView(bodyText(t(
            "Kelola tab aktif di RAM & cookie login",
            "Manage active RAM tabs & login cookies"
        )))
        col.addView(warmCard)

        val tabCard = card()
        tabCard.addView(cardTitle(t("Tab Aktif di RAM", "Active RAM Tabs")))
        tabCard.addView(bodyText(
            "${webViews.size} WebView " + t("terbuka", "open") + "\n" +
                t(
                    "Menutup tab RAM melepaskan memori WebView tanpa menghapus cookie login akun. " +
                        "Slot yang ditutup tidak menerima broadcast/diskusi sampai dibuka lagi.",
                    "Closing a RAM tab frees WebView memory without deleting the account login cookies. " +
                        "A closed slot receives no broadcast/discussion until reopened."
                )
        ))
        slots.forEach { slot ->
            val warm = webViews.containsKey(slot.id)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(TextView(this@MainActivity).apply {
                    text = statusDot(slot.id) + slot.name +
                        if (warm) " • " + t("hangat", "warm") else " • " + t("tertutup", "closed")
                    textSize = 15f
                    setTextColor(p.fg)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (warm) {
                    addView(smallButton(t("Tutup tab", "Close tab"), t("Tutup tab RAM", "Close RAM tab")) {
                        closeWarmTab(slot)
                        showPage(Page.SESI)
                    })
                } else {
                    addView(smallButton(t("Buka", "Open"), t("Buka slot", "Open slot")) {
                        openSlot(slot.id)
                    })
                }
            }
            tabCard.addView(row)
        }
        col.addView(tabCard)

        val cookieCard = card()
        val cookieHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cardTitle(t("Cookie Login Tersimpan", "Saved Login Cookies")).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = "${slots.size} profil"
                textSize = 11f
                setTextColor(p.muted)
                background = roundedBg(p.card, dp(14)).apply { setStroke(dp(1), p.border) }
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
        }
        cookieCard.addView(cookieHead)
        cookieCard.addView(bodyText(t(
            "Tiap slot punya profile cookie sendiri. Menghapus data satu slot me-logout slot itu saja.",
            "Each slot has its own cookie profile. Clearing one slot logs out only that slot."
        )))
        slots.forEach { slot ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(TextView(this@MainActivity).apply {
                    text = "● ${slot.name} (${slot.profileName})"
                    textSize = 14f
                    setTextColor(parseColorSafe(slot.colorHex))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(smallButton(t("Hapus data", "Clear data"), t("Hapus data slot", "Clear slot data")) {
                    confirmClearSlotData(slot)
                })
            }
            cookieCard.addView(row)
        }
        col.addView(cookieCard)

        if (slots.isEmpty()) {
            col.addView(bodyText(t(
                "Belum ada akun tertaut. Tambahkan akun dulu dari halaman utama.",
                "No linked accounts yet. Add an account from the home page."
            )))
        }
        return pageScroll(col)
    }

    /** Tutup tab RAM: WebView dihancurkan, cookie profile tetap tersimpan. */
    private fun closeWarmTab(slot: Slot) {
        slotErrors.remove(slot.id)
        loadingSlots.remove(slot.id)
        webViews.remove(slot.id)?.let { webView ->
            container.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }
        if (activeSlotId == slot.id) {
            activeSlotId = slots.firstOrNull { webViews.containsKey(it.id) }?.id
                ?: slots.firstOrNull()?.id
        }
        rebuildTabs()
        toast(t(
            "Tab ${slot.name} ditutup. Cookie login tetap tersimpan.",
            "${slot.name} tab closed. Login cookies kept."
        ))
    }

    // ---------- Halaman Pengaturan ----------

    private fun buildPengaturanPage(): View {
        val p = palette()
        val col = pageColumn()
        col.addView(pageTitle(
            t("PENGATURAN", "SETTINGS"),
            t("TAMPILAN, WALLPAPER, DAN TEMA", "APPEARANCE, WALLPAPER, AND THEME")
        ))

        // Bahasa + tampilan daftar
        val langCard = card()
        langCard.addView(cardTitle(t("Bahasa", "Language")))
        val langRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        langRow.addView(choiceButton("Bahasa Indonesia", store.language == "id") {
            store.language = "id"
            applyTheme()
            showPage(Page.PENGATURAN)
        })
        langRow.addView(choiceButton("English", store.language == "en") {
            store.language = "en"
            applyTheme()
            showPage(Page.PENGATURAN)
        })
        langCard.addView(langRow)
        langCard.addView(cardTitle(t("Tampilan Daftar Akun", "Account List View")).apply {
            setPadding(0, dp(14), 0, dp(6))
        })
        val gridRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        gridRow.addView(choiceButton("▦ Grid", store.gridMode) {
            store.gridMode = true
            showPage(Page.PENGATURAN)
        })
        gridRow.addView(choiceButton("☰ List", !store.gridMode) {
            store.gridMode = false
            showPage(Page.PENGATURAN)
        })
        langCard.addView(gridRow)
        col.addView(langCard)

        // Wallpaper gradien
        val wpCard = card()
        wpCard.addView(cardTitle("Wallpaper"))
        var wpRow: LinearLayout? = null
        wallpaperChoices.forEachIndexed { index, (key, labels) ->
            if (index % 3 == 0) {
                wpRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                wpCard.addView(wpRow)
            }
            val colors = wallpaperColors(key, true)
            val selected = store.wallpaper == key
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                isClickable = true
                isFocusable = true
                minimumHeight = dp(48)
                contentDescription = if (store.language == "en") labels.second else labels.first
                addView(View(this@MainActivity).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR, colors
                    ).apply {
                        cornerRadius = dp(14).toFloat()
                        if (selected) setStroke(dp(3), p.accent)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(72)
                    )
                })
                addView(TextView(this@MainActivity).apply {
                    text = (if (selected) "✓ " else "") +
                        if (store.language == "en") labels.second else labels.first
                    textSize = 12f
                    setTextColor(p.fg)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(4), 0, dp(4))
                })
                setOnClickListener {
                    store.wallpaper = key
                    applyTheme()
                    showPage(Page.PENGATURAN)
                }
            }
            wpRow?.addView(cell)
        }
        col.addView(wpCard)

        // Tema + terang/gelap
        val themeCard = card()
        themeCard.addView(cardTitle(t("Tema", "Theme")))
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "smooth" to t("Tema Smooth", "Smooth Theme"),
            "aurora" to "Aurora",
            "obsidian" to "Obsidian"
        ).forEach { (key, label) ->
            themeRow.addView(choiceButton(label, store.themeName == key) {
                store.themeName = key
                if (key == "obsidian") store.wallpaper = "obsidian"
                if (key == "smooth") store.wallpaper = "smooth"
                if (key == "aurora" && store.wallpaper in listOf("obsidian", "smooth")) {
                    store.wallpaper = "aurora"
                }
                applyTheme()
                showPage(Page.PENGATURAN)
            })
        }
        themeCard.addView(themeRow)
        val darkRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        darkRow.addView(choiceButton("☀ " + t("Cerah", "Light"), !store.darkMode) {
            store.darkMode = false
            applyTheme()
            showPage(Page.PENGATURAN)
        })
        darkRow.addView(choiceButton("☾ " + t("Gelap", "Dark"), store.darkMode) {
            store.darkMode = true
            applyTheme()
            showPage(Page.PENGATURAN)
        })
        themeCard.addView(darkRow)
        col.addView(themeCard)

        // Slot tetap hidup + baterai
        val aliveCard = card()
        aliveCard.addView(cardTitle(t("Slot Tetap Hidup", "Keep Slots Alive")))
        aliveCard.addView(Switch(this).apply {
            text = t("Jaga slot tetap hidup", "Keep slots alive")
            setTextColor(p.fg)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(48)
            isChecked = store.keepAliveEnabled
            setOnCheckedChangeListener { _, checked ->
                store.keepAliveEnabled = checked
                if (checked) {
                    requestNotificationPermissionIfNeeded()
                    KeepAliveService.start(this@MainActivity, slots.size)
                } else {
                    KeepAliveService.stop(this@MainActivity)
                }
            }
        })
        aliveCard.addView(bodyText(t(
            "Membantu Android tidak menutup slot hangat di latar belakang. " +
                "Baterai lebih boros saat menyala.",
            "Helps Android keep warm slots alive in the background. Uses more battery."
        )))
        val batteryExempt = isBatteryExempt()
        aliveCard.addView(bodyText(
            t("Optimasi baterai: ", "Battery optimization: ") +
                if (batteryExempt) {
                    t("Musenatix sudah dibebaskan.", "Musenatix is already exempt.")
                } else {
                    t(
                        "masih dibatasi. Android atau HyperOS bisa tetap menutup slot hangat. " +
                            "Di HyperOS juga aktifkan Mulai otomatis untuk Musenatix di Pengaturan, " +
                            "Aplikasi, Musenatix, dan kunci aplikasinya di layar recent.",
                        "still restricted. Android or HyperOS may still close warm slots."
                    )
                }
        ).apply { setPadding(0, dp(10), 0, dp(6)) })
        if (!batteryExempt) {
            aliveCard.addView(fullButton(
                "🗑 " + t("Bebaskan dari optimasi baterai", "Exempt from battery optimization")
            ) { requestBatteryExemption() })
        }
        col.addView(aliveCard)

        // Jaringan: proxy per slot, VPN, IP
        val netCard = card()
        netCard.addView(cardTitle(t("Jaringan", "Network")))
        netCard.addView(bodyText(t(
            "Proxy diatur per slot agen. Jujur teknis: AndroidX ProxyController itu global " +
                "untuk semua WebView, tidak ada API proxy per slot. Jadi konfigurasi tiap slot " +
                "diterapkan sebagai proxy global aktif mengikuti slot yang sedang dibuka — " +
                "bukan per-slot simultan. Slot latar ikut proxy slot aktif.\n" +
                "Tidak ada proxy publik bawaan: sesi login Muse lewat server orang asing tidak aman. " +
                "Isi atau import proxy milikmu sendiri, lalu tes sebelum dipakai.",
            "Proxy is configured per agent slot. Honest technical note: AndroidX ProxyController " +
                "is global for all WebViews; there is no per-slot proxy API. Each slot's config is " +
                "applied as the active global proxy following the opened slot — not simultaneous " +
                "per-slot. Background slots follow the active slot's proxy.\n" +
                "No bundled public proxies: routing Muse logins through strangers' servers is unsafe. " +
                "Enter or import your own proxy and test it first."
        )))
        slots.forEach { slot ->
            val proxy = ProxyStore.load(this, slot.id)
            val statusLine = when {
                proxy.host.isBlank() -> t("belum diatur", "not configured")
                proxy.lastStatus.isNotBlank() -> proxy.summary() + " • " + proxy.lastStatus
                else -> proxy.summary()
            }
            netCard.addView(fullButton("● ${slot.name}: $statusLine") {
                showProxyEditor(slot)
            })
        }
        netCard.addView(fullButton(t("Import daftar proxy (paste banyak baris)", "Import proxy list (paste lines)")) {
            showProxyImport()
        })
        val presets = ProxyStore.loadPresets(this)
        if (presets.isNotEmpty()) {
            netCard.addView(cardTitle(t("Preset proxy tersimpan", "Saved proxy presets")).apply {
                setPadding(0, dp(12), 0, dp(6))
            })
            presets.forEachIndexed { index, preset ->
                netCard.addView(fullButton("${index + 1}. ${preset.summary()}") {
                    showAssignPreset(preset)
                })
            }
        }
        val vpnOn = isVpnActive()
        netCard.addView(bodyText(
            t("VPN sistem: ", "System VPN: ") +
                if (vpnOn) t("aktif", "active") else t("tidak aktif", "inactive") +
                t(
                    ". VPN mengikuti sistem Android, bukan diatur aplikasi ini.",
                    ". VPN follows Android system settings, not this app."
                )
        ).apply { setPadding(0, dp(10), 0, dp(6)) })
        val ipResult = bodyText("")
        netCard.addView(fullButton(t("Cek IP publik", "Check public IP")) {
            ipResult.text = t("Mengecek…", "Checking…")
            Net.getAsync("https://api.ipify.org?format=json") { result ->
                handler.post {
                    ipResult.text = if (result.error != null || result.code !in 200..299) {
                        t("Cek IP gagal: ", "IP check failed: ") +
                            (result.error ?: "HTTP ${result.code}")
                    } else {
                        val ip = try {
                            JSONObject(result.body).optString("ip")
                        } catch (e: Exception) {
                            result.body.trim()
                        }
                        t("IP publik aplikasi: ", "App public IP: ") + ip + "\n" + t(
                            "Catatan: proxy WebView global bisa membuat IP slot berbeda.",
                            "Note: the global WebView proxy may make slot IPs differ."
                        )
                    }
                }
            }
        })
        netCard.addView(ipResult)
        col.addView(netCard)

        // KontenHub + update + tentang
        val opsCard = card()
        opsCard.addView(cardTitle(t("KontenHub (stok read-only)", "KontenHub (read-only stock)")))
        val tokenInput = dialogInput(
            if (store.kontenhubToken.isBlank()) t("Token KontenHub", "KontenHub token")
            else t(
                "Token tersimpan (••••) — isi untuk ganti, kosongkan untuk hapus",
                "Token saved (••••) — enter to replace, empty to delete"
            )
        ).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        opsCard.addView(tokenInput)
        opsCard.addView(fullButton(t("Simpan token KontenHub", "Save KontenHub token")) {
            store.kontenhubToken = tokenInput.text.toString()
            tokenInput.setText("")
            toast(
                if (store.kontenhubToken.isBlank()) t("Token KontenHub dihapus", "KontenHub token deleted")
                else t("Token KontenHub tersimpan", "KontenHub token saved")
            )
        })
        opsCard.addView(fullButton(t("Cek update (GitHub Release)", "Check update (GitHub Release)")) {
            checkUpdate()
        })
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            "?"
        }
        opsCard.addView(bodyText(
            "\n" + t("Tentang Musenatix", "About Musenatix") + " • " +
                t("Versi", "Version") + " $versionName\n" +
                if (multiProfileSupported) {
                    "MULTI_PROFILE: supported"
                } else {
                    "MULTI_PROFILE: NOT supported — " +
                        t("isolasi sesi tidak terjamin", "session isolation not guaranteed")
                }
        ))
        col.addView(opsCard)
        return pageScroll(col)
    }

    private fun choiceButton(label: String, selected: Boolean, onClick: () -> Unit): Button {
        val p = palette()
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            if (selected) {
                background = roundedBg(Color.WHITE, dp(22))
                setTextColor(Color.parseColor("#14141A"))
                typeface = Typeface.DEFAULT_BOLD
            } else {
                background = roundedBg(p.card, dp(22)).apply { setStroke(dp(1), p.border) }
                setTextColor(p.fg)
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
            setOnClickListener { onClick() }
        }
    }

    private fun isBatteryExempt(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (e: Exception) {
            false
        }
    }

    private fun requestBatteryExemption() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e2: Exception) {
                toast(t("Tidak bisa membuka pengaturan baterai", "Cannot open battery settings"))
            }
        }
    }

    private fun isVpnActive(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } catch (e: Exception) {
            false
        }
    }

    // ---------- Editor proxy per slot ----------

    private fun showProxyEditor(slot: Slot) {
        val proxy = ProxyStore.load(this, slot.id)
        val layout = dialogLayout()
        layout.addView(bodyTextDark(t(
            "Proxy untuk slot ${slot.name}. Diterapkan sebagai proxy global aktif " +
                "saat slot ini dibuka (bukan per-slot simultan). Password disimpan " +
                "terenkripsi AndroidKeyStore. Catatan: WebView tidak mendukung " +
                "username/password proxy — proxy berpassword mungkin gagal di WebView " +
                "walau tes native lolos; proxy whitelist IP paling aman.",
            "Proxy for slot ${slot.name}. Applied as the active global proxy when this " +
                "slot is opened (not simultaneous per-slot). Password is stored encrypted " +
                "with AndroidKeyStore. Note: WebView does not support proxy username/password."
        )))
        val hostInput = dialogInput(t("Host proxy, mis. 1.2.3.4 atau proxy.contoh.com", "Proxy host"))
            .apply { setText(proxy.host) }
        layout.addView(hostInput)
        val portInput = dialogInput(t("Port, mis. 8080", "Port")).apply {
            setText(if (proxy.port > 0) proxy.port.toString() else "")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        layout.addView(portInput)
        val typeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                listOf("HTTP", "SOCKS5")
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(if (proxy.type == "socks5") 1 else 0)
            minimumHeight = dp(48)
        }
        layout.addView(typeSpinner)
        val userInput = dialogInput(t("Username (opsional)", "Username (optional)"))
            .apply { setText(proxy.username) }
        layout.addView(userInput)
        val passInput = dialogInput(
            if (proxy.password.isBlank()) t("Password (opsional)", "Password (optional)")
            else t("Password tersimpan (••••) — isi untuk ganti", "Password saved (••••) — enter to replace")
        ).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(passInput)
        val enabledSwitch = Switch(this).apply {
            text = t("Aktif untuk slot ini", "Enabled for this slot")
            setTextColor(Color.WHITE)
            textSize = 15f
            minHeight = dp(48)
            isChecked = proxy.enabled
        }
        layout.addView(enabledSwitch)
        val statusText = TextView(this).apply {
            text = if (proxy.lastStatus.isNotBlank()) {
                t("Tes terakhir: ", "Last test: ") + proxy.lastStatus +
                    if (proxy.lastIp.isNotBlank()) " • IP ${proxy.lastIp}" else ""
            } else {
                t("Belum pernah dites.", "Never tested.")
            }
            setTextColor(Color.parseColor("#BDBDBD"))
            textSize = 13f
            setPadding(0, dp(8), 0, dp(8))
        }
        layout.addView(statusText)

        fun collect(): SlotProxy = SlotProxy(
            host = hostInput.text.toString().trim(),
            port = portInput.text.toString().trim().toIntOrNull() ?: 0,
            type = if (typeSpinner.selectedItemPosition == 1) "socks5" else "http",
            username = userInput.text.toString().trim(),
            password = passInput.text.toString().ifBlank { proxy.password },
            enabled = enabledSwitch.isChecked,
            lastStatus = proxy.lastStatus,
            lastIp = proxy.lastIp,
            lastLatencyMs = proxy.lastLatencyMs,
            lastCheckedMs = proxy.lastCheckedMs
        )

        layout.addView(Button(this).apply {
            text = t("Tes proxy ini", "Test this proxy")
            isAllCaps = false
            minHeight = dp(48)
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            setOnClickListener {
                val candidate = collect()
                statusText.text = t("Mengetes proxy…", "Testing proxy…")
                Thread {
                    val result = ProxyStore.test(candidate)
                    handler.post {
                        val now = System.currentTimeMillis()
                        candidate.lastCheckedMs = now
                        candidate.lastLatencyMs = result.latencyMs
                        candidate.lastIp = result.ip
                        candidate.lastStatus = if (result.ok) {
                            t("sehat", "healthy") + " • ${result.latencyMs} ms"
                        } else {
                            t("gagal", "failed") + ": ${result.error}"
                        }
                        ProxyStore.save(this@MainActivity, slot.id, candidate)
                        statusText.text = t("Tes terakhir: ", "Last test: ") +
                            candidate.lastStatus +
                            if (result.ip.isNotBlank()) " • IP ${result.ip}" else ""
                    }
                }.apply { isDaemon = true }.start()
            }
        })

        val scroll = ScrollView(this).apply { addView(layout) }
        AlertDialog.Builder(this)
            .setTitle("Proxy — ${slot.name}")
            .setView(scroll)
            .setPositiveButton(t("Simpan", "Save")) { _, _ ->
                val saved = collect()
                ProxyStore.save(this, slot.id, saved)
                if (activeSlotId == slot.id) applyProxyForSlot(slot)
                toast(t("Proxy ${slot.name} tersimpan", "Proxy for ${slot.name} saved"))
                if (currentPage == Page.PENGATURAN) showPage(Page.PENGATURAN)
            }
            .setNeutralButton(t("Hapus proxy", "Delete proxy")) { _, _ ->
                ProxyStore.save(this, slot.id, SlotProxy())
                if (activeSlotId == slot.id) applyProxyForSlot(slot)
                toast(t("Proxy ${slot.name} dihapus", "Proxy for ${slot.name} deleted"))
                if (currentPage == Page.PENGATURAN) showPage(Page.PENGATURAN)
            }
            .setNegativeButton(t("Batal", "Cancel"), null)
            .show()
    }

    private fun showProxyImport() {
        val layout = dialogLayout()
        layout.addView(bodyTextDark(t(
            "Paste daftar proxy milikmu, satu per baris. Format: host:port, " +
                "host:port:user:pass, atau socks5://user:pass@host:port. " +
                "Hasil import jadi preset; ketuk preset untuk memasang ke slot.",
            "Paste your own proxy list, one per line: host:port, host:port:user:pass, " +
                "or socks5://user:pass@host:port. Imported entries become presets."
        )))
        val input = dialogInput("1.2.3.4:8080\nsocks5://user:pass@5.6.7.8:1080").apply {
            minLines = 6
            gravity = Gravity.TOP
        }
        layout.addView(input)
        AlertDialog.Builder(this)
            .setTitle(t("Import daftar proxy", "Import proxy list"))
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton("Import") { _, _ ->
                val lines = input.text.toString().lines()
                val parsed = lines.mapNotNull { ProxyStore.parseLine(it) }
                val failed = lines.count { it.isNotBlank() && !it.trim().startsWith("#") } - parsed.size
                if (parsed.isEmpty()) {
                    toast(t("Tidak ada baris proxy yang terbaca.", "No readable proxy lines."))
                } else {
                    val presets = ProxyStore.loadPresets(this)
                    presets.addAll(parsed)
                    ProxyStore.savePresets(this, presets)
                    toast(
                        "${parsed.size} " + t("preset proxy diimport", "proxy presets imported") +
                            if (failed > 0) " • $failed " + t("baris gagal dibaca", "lines unreadable") else ""
                    )
                    if (currentPage == Page.PENGATURAN) showPage(Page.PENGATURAN)
                }
            }
            .setNegativeButton(t("Batal", "Cancel"), null)
            .show()
    }

    private fun showAssignPreset(preset: SlotProxy) {
        val names = slots.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(t("Pasang ${preset.summary()} ke slot", "Assign ${preset.summary()} to slot"))
            .setItems(names) { _, which ->
                val slot = slots[which]
                ProxyStore.save(this, slot.id, preset.copy(enabled = true))
                if (activeSlotId == slot.id) applyProxyForSlot(slot)
                toast(t("Proxy dipasang ke ${slot.name}", "Proxy assigned to ${slot.name}"))
                if (currentPage == Page.PENGATURAN) showPage(Page.PENGATURAN)
            }
            .setNegativeButton(t("Batal", "Cancel"), null)
            .show()
    }

    private fun bodyTextDark(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#E0E0E0"))
        textSize = 13f
        setLineSpacing(0f, 1.25f)
        setPadding(0, dp(4), 0, dp(8))
    }

    // ---------- Halaman slot (browser) ----------

    private fun buildSlotPage(): LinearLayout {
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

    private fun refreshUrlBar() {
        if (!::urlText.isInitialized) return
        val url = activeWebView()?.url ?: activeSlotId?.let { slotUrls[it] } ?: HOME_URL
        urlText.text = url
        val p = palette()
        urlText.setTextColor(p.fg)
        urlText.background = roundedBg(p.card, dp(24)).apply { setStroke(dp(1), p.border) }
    }

    private fun refreshLoadUi() {
        if (!::progressBar.isInitialized) return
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

    private fun rebuildTabs() {
        if (!::tabRow.isInitialized) return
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

    private fun showSlot(slotId: String) {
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

    private fun activeWebView(): WebView? = activeSlotId?.let { webViews[it] }

    // ---------- WebView per slot ----------

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    private fun ensureWebView(slot: Slot): WebView {
        webViews[slot.id]?.let { return it }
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
        webView.webViewClient = SlotWebViewClient(slot.id)
        webView.webChromeClient = SlotChromeClient(slot.id)
        // DownloadListener terikat slot ASAL, bukan slot aktif.
        webView.setDownloadListener(SlotDownloadListener(slot.id))
        webView.addJavascriptInterface(DownloadBridge(slot.id), "MusenatixDownload")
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
        webView.loadUrl(HOME_URL)
        return webView
    }

    private fun showLinkActions(slot: Slot, url: String) {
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

    private inner class SlotWebViewClient(private val slotId: String) : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            loadingSlots.add(slotId)
            slotErrors.remove(slotId)
            if (!url.isNullOrBlank()) slotUrls[slotId] = url
            refreshLoadUi()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            loadingSlots.remove(slotId)
            if (!url.isNullOrBlank()) slotUrls[slotId] = url
            refreshLoadUi()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            if (!url.isNullOrBlank()) {
                slotUrls[slotId] = url
                if (slotId == activeSlotId) refreshUrlBar()
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (request.isForMainFrame) {
                loadingSlots.remove(slotId)
                slotErrors[slotId] = error.description?.toString()
                    ?: "kesalahan jaringan (${error.errorCode})"
                refreshLoadUi()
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
                    val slot = slots.firstOrNull { it.id == slotId }
                    if (slot != null) {
                        startDownloadForUrl(slot, uri.toString(), null, null, null)
                    }
                    true
                }
                else -> openExternal(uri) // intent:, mailto:, tel:, whatsapp:, dll
            }
        }
    }

    private fun openExternal(uri: Uri): Boolean {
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

    private inner class SlotChromeClient(private val slotId: String) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (slotId == activeSlotId && ::progressBar.isInitialized) {
                progressBar.progress = newProgress
                progressBar.visibility =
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
            val slot = slots.firstOrNull { it.id == slotId } ?: return false
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val popup = WebView(this@MainActivity)
            if (multiProfileSupported) {
                ProfileStore.getInstance().getOrCreateProfile(slot.profileName)
                WebViewCompat.setProfile(popup, slot.profileName)
            }
            popup.settings.javaScriptEnabled = true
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
            handler.post {
                when {
                    url.startsWith("http://") || url.startsWith("https://") -> {
                        ensureWebView(slot).loadUrl(url)
                        openSlot(slot.id)
                    }
                    url.startsWith("blob:") || url.startsWith("data:") ->
                        startDownloadForUrl(slot, url, null, null, null)
                    else -> openExternal(Uri.parse(url))
                }
            }
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams
        ): Boolean {
            this@MainActivity.filePathCallback?.onReceiveValue(null)
            this@MainActivity.filePathCallback = filePathCallback
            val intent = fileChooserParams.createIntent().apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            return try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_FILE_CHOOSER)
                true
            } catch (e: Exception) {
                this@MainActivity.filePathCallback = null
                Toast.makeText(
                    this@MainActivity,
                    t("Tidak bisa membuka pemilih file", "Cannot open file picker"),
                    Toast.LENGTH_SHORT
                ).show()
                false
            }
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
        }
    }

    // ---------- Unduhan (slot asal, cookie + Referer, blob/data) ----------

    private inner class SlotDownloadListener(private val slotId: String) : DownloadListener {
        override fun onDownloadStart(
            url: String,
            userAgent: String,
            contentDisposition: String,
            mimeType: String,
            contentLength: Long
        ) {
            val slot = slots.firstOrNull { it.id == slotId } ?: return
            startDownloadForUrl(slot, url, userAgent, contentDisposition, mimeType)
        }
    }

    private fun startDownloadForUrl(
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

    private fun cookieForSlot(slot: Slot, url: String): String? {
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

    private fun startHttpDownload(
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
        Thread {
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
                    notifyDownloadDone(entryId, fileName, true, saved.displayPath, saved.uri, mimeType)
                    toast(t("Unduhan selesai: ${saved.displayPath}", "Download done: ${saved.displayPath}"))
                }
            } catch (e: Exception) {
                val reason = e.message ?: e.javaClass.simpleName
                store.updateDownloadEntry(entryId, "Gagal", reason)
                handler.post {
                    notifyDownloadDone(entryId, fileName, false, reason, null, mimeType)
                    toast(t("Unduhan gagal: $reason", "Download failed: $reason"))
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun startBlobDownload(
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

    /** Bridge blob:/data: — chunk base64 dari halaman slot asal. */
    private inner class DownloadBridge(private val slotId: String) {
        private val buffers = mutableMapOf<String, ByteArrayOutputStream>()
        private val mimes = mutableMapOf<String, String>()
        private val entryIds = mutableMapOf<String, String>()

        @JavascriptInterface
        fun start(fileName: String, mimeType: String, totalBytes: Int) {
            val slot = slots.firstOrNull { it.id == slotId } ?: return
            val entryId = UUID.randomUUID().toString()
            synchronized(buffers) {
                buffers[fileName] = ByteArrayOutputStream()
                mimes[fileName] = mimeType
                entryIds[fileName] = entryId
            }
            store.addDownloadEntry(
                DownloadEntry(
                    entryId, System.currentTimeMillis(), slot.name,
                    fileName, "Mengunduh", "blob/data $totalBytes byte", "blob:"
                )
            )
            store.recordActivity()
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
            val slot = slots.firstOrNull { it.id == slotId } ?: return
            val bytes: ByteArray
            val mime: String?
            val entryId: String?
            synchronized(buffers) {
                bytes = buffers.remove(fileName)?.toByteArray() ?: ByteArray(0)
                mime = mimes.remove(fileName)
                entryId = entryIds.remove(fileName)
            }
            Thread {
                try {
                    if (bytes.isEmpty()) throw Downloads.DownloadException("File blob kosong")
                    val saved = Downloads.saveBytes(this@MainActivity, fileName, mime, bytes)
                    if (entryId != null) {
                        store.updateDownloadEntry(entryId, "Selesai", saved.displayPath)
                    }
                    handler.post {
                        if (entryId != null) {
                            notifyDownloadDone(entryId, fileName, true, saved.displayPath, saved.uri, mime)
                        }
                        toast(t("Unduhan selesai: ${saved.displayPath}", "Download done: ${saved.displayPath}"))
                    }
                } catch (e: Exception) {
                    val reason = e.message ?: e.javaClass.simpleName
                    if (entryId != null) store.updateDownloadEntry(entryId, "Gagal", reason)
                    handler.post {
                        toast(t("Unduhan gagal: $reason", "Download failed: $reason"))
                    }
                }
            }.apply { isDaemon = true }.start()
        }

        @JavascriptInterface
        fun fail(fileName: String, reason: String) {
            val slot = slots.firstOrNull { it.id == slotId } ?: return
            val entryId: String?
            synchronized(buffers) {
                buffers.remove(fileName)
                mimes.remove(fileName)
                entryId = entryIds.remove(fileName)
            }
            if (entryId != null) {
                store.updateDownloadEntry(entryId, "Gagal", reason)
            } else {
                store.addDownloadEntry(
                    DownloadEntry(
                        UUID.randomUUID().toString(), System.currentTimeMillis(), slot.name,
                        fileName, "Gagal", reason, "blob:"
                    )
                )
            }
            handler.post {
                toast(t("Unduhan gagal: $reason", "Download failed: $reason"))
            }
        }
    }

    private fun downloadNotificationManager(): NotificationManager {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    "musenatix_download", t("Unduhan Musenatix", "Musenatix downloads"),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        return manager
    }

    private fun notifyDownloadProgress(entryId: String, fileName: String, downloaded: Long, total: Long) {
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

    private fun notifyDownloadDone(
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

    private fun showAddSlot() {
        val input = dialogInput("Nama slot, mis. Agen Baru")
        AlertDialog.Builder(this)
            .setTitle("Tambah slot")
            .setView(input)
            .setPositiveButton("Tambah") { _, _ ->
                val name = input.text.toString().trim().take(24)
                    .ifBlank { "Slot ${slots.size + 1}" }
                if (slots.any { it.name.equals(name, ignoreCase = true) }) {
                    toast("Nama slot \"$name\" sudah dipakai. Pakai nama lain.")
                    return@setPositiveButton
                }
                val color = SlotColors.choices[slots.size % SlotColors.choices.size].first
                val slot = store.newSlot(name, color)
                slots.add(slot)
                store.save(slots)
                ensureWebView(slot)
                openSlot(slot.id)
                restartKeepAliveIfNeeded()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showSlotActions(slot: Slot) {
        val actions = arrayOf(
            "Ganti nama",
            "Ganti warna",
            "Hapus data slot ini",
            "Hapus slot"
        )
        AlertDialog.Builder(this)
            .setTitle(slot.name)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> showRenameSlot(slot)
                    1 -> showColorPicker(slot)
                    2 -> confirmClearSlotData(slot)
                    3 -> confirmDeleteSlot(slot)
                }
            }
            .show()
    }

    private fun showRenameSlot(slot: Slot) {
        val input = dialogInput("Nama slot").apply {
            setText(slot.name)
            setSelection(slot.name.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Ganti nama slot")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text.toString().trim().take(24)
                if (name.isNotBlank() &&
                    slots.any { it.id != slot.id && it.name.equals(name, ignoreCase = true) }
                ) {
                    toast("Nama slot \"$name\" sudah dipakai. Pakai nama lain.")
                } else if (name.isNotBlank()) {
                    slot.name = name
                    store.save(slots)
                    rebuildTabs()
                    if (currentPage == Page.AKUN) showPage(Page.AKUN)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showColorPicker(slot: Slot) {
        val labels = SlotColors.choices.map { it.second }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Warna slot ${slot.name}")
            .setItems(labels) { _, which ->
                slot.colorHex = SlotColors.choices[which].first
                store.save(slots)
                rebuildTabs()
            }
            .show()
    }

    private fun confirmClearSlotData(slot: Slot) {
        AlertDialog.Builder(this)
            .setTitle("Hapus data ${slot.name}?")
            .setMessage(
                if (multiProfileSupported) {
                    "Cookie dan storage slot ini saja yang dihapus. " +
                        "Slot ini akan logout; slot lain tidak terpengaruh."
                } else {
                    "HP ini tidak mendukung sesi terpisah: menghapus data akan " +
                        "me-logout SEMUA slot sekaligus."
                }
            )
            .setPositiveButton("Hapus data") { _, _ -> clearSlotData(slot) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun clearSlotData(slot: Slot) {
        if (multiProfileSupported) {
            ProfileStore.getInstance().getProfile(slot.profileName)?.let { profile ->
                profile.cookieManager.removeAllCookies(null)
                profile.cookieManager.flush()
                profile.webStorage.deleteAllData()
                profile.geolocationPermissions.clearAll()
            }
        } else {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        webViews[slot.id]?.apply {
            clearCache(true)
            clearHistory()
            loadUrl(HOME_URL)
        }
        Toast.makeText(this, "Data ${slot.name} dihapus", Toast.LENGTH_SHORT).show()
    }

    private fun confirmDeleteSlot(slot: Slot) {
        if (slots.size <= 1) {
            Toast.makeText(this, "Minimal harus ada 1 slot", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Hapus slot ${slot.name}?")
            .setMessage("Slot dihapus dari daftar. Sesi login slot ini tidak bisa dipakai lagi dari aplikasi.")
            .setPositiveButton("Hapus slot") { _, _ -> deleteSlot(slot) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun deleteSlot(slot: Slot) {
        // Bersihkan cookie/storage slot ini dulu supaya sesi tidak tertinggal yatim.
        if (multiProfileSupported) {
            ProfileStore.getInstance().getProfile(slot.profileName)?.let { profile ->
                profile.cookieManager.removeAllCookies(null)
                profile.cookieManager.flush()
                profile.webStorage.deleteAllData()
                profile.geolocationPermissions.clearAll()
            }
        }
        slotErrors.remove(slot.id)
        loadingSlots.remove(slot.id)
        val wasActive = slot.id == activeSlotId
        webViews.remove(slot.id)?.let { webView ->
            container.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }
        slots.remove(slot)
        store.save(slots)
        if (wasActive && slots.isNotEmpty()) {
            openSlot(slots.first().id)
        } else {
            rebuildTabs()
            if (currentPage == Page.AKUN) showPage(Page.AKUN)
        }
        restartKeepAliveIfNeeded()
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Musenatix", text))
    }

    /** evaluateJavascript -> JSONObject hasil snippet (snippet selalu return JSON string). */
    private fun evalJson(webView: WebView, js: String, callback: (JSONObject?) -> Unit) {
        try {
            webView.evaluateJavascript(js) { raw ->
                val obj = try {
                    if (raw == null || raw == "null") null
                    else JSONObject(JSONTokener(raw).nextValue() as String)
                } catch (e: Exception) {
                    null
                }
                callback(obj)
            }
        } catch (e: Exception) {
            callback(null)
        }
    }

    /**
     * Kirim teks ke satu slot: isi composer -> jeda -> klik kirim.
     * Callback (sukses, pesan). Gagal di titik mana pun = sukses false,
     * pemanggil wajib fallback clipboard manual.
     */
    private fun sendToSlot(slot: Slot, text: String, callback: (Boolean, String) -> Unit) {
        val webView = webViews[slot.id]
        if (webView == null) {
            callback(false, "WebView slot belum ada")
            return
        }
        evalJson(webView, JsSnippets.fillComposer(text)) { fill ->
            if (fill?.optBoolean("ok") != true) {
                callback(false, fill?.optString("error") ?: "injeksi composer gagal")
                return@evalJson
            }
            handler.postDelayed({
                evalJson(webView, JsSnippets.clickSend()) { click ->
                    if (click?.optBoolean("ok") == true) {
                        store.incrementSent(slot.id)
                        callback(true, "terkirim")
                    } else {
                        callback(
                            false,
                            "teks terisi tapi tombol kirim tidak ketemu — tekan kirim manual di slot ${slot.name}"
                        )
                    }
                }
            }, 450)
        }
    }

    private fun readLastReply(slot: Slot, callback: (String?) -> Unit) {
        val webView = webViews[slot.id] ?: run { callback(null); return }
        evalJson(webView, JsSnippets.lastReply()) { obj ->
            val text = obj?.optString("text")?.trim()
            callback(if (obj?.optBoolean("ok") == true && !text.isNullOrBlank()) text else null)
        }
    }

    // ---------- v2: Broadcast ----------

    private fun showBroadcast() {
        val layout = dialogLayout()
        val input = dialogInput("Pesan untuk semua slot terpilih").apply {
            minLines = 3
            gravity = Gravity.TOP
        }
        layout.addView(input)
        layout.addView(sectionLabel("Slot tujuan:"))
        val checks = slots.map { slot ->
            slotCheckBox(slot).also { layout.addView(it) }
        }
        val scroll = ScrollView(this).apply { addView(layout) }
        AlertDialog.Builder(this)
            .setTitle("Broadcast")
            .setView(scroll)
            .setPositiveButton("Kirim") { _, _ ->
                val text = input.text.toString().trim()
                val targets = slots.filterIndexed { i, _ -> checks[i].isChecked }
                if (text.isBlank() || targets.isEmpty()) {
                    toast("Pesan kosong atau tidak ada slot tujuan")
                } else {
                    doBroadcast(text, targets)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun doBroadcast(text: String, targets: List<Slot>) {
        store.broadcastCount = store.broadcastCount + 1
        val results = mutableListOf<String>()
        var remaining = targets.size
        var anyFailed = false
        targets.forEach { slot ->
            sendToSlot(slot, text) { ok, msg ->
                synchronized(results) {
                    results.add("${if (ok) "✓" else "✗"} ${slot.name}: $msg")
                    if (!ok) anyFailed = true
                    remaining--
                    if (remaining == 0) {
                        if (anyFailed) {
                            // Fallback manual wajib: teks di clipboard, user paste di slot gagal.
                            copyToClipboard(text)
                            toast(
                                "Broadcast selesai sebagian. Teks disalin ke clipboard — " +
                                    "paste manual di slot yang gagal.\n" + results.joinToString("\n")
                            )
                        } else {
                            toast("Broadcast terkirim ke ${targets.size} slot")
                        }
                    }
                }
            }
        }
    }

    private enum class SlotStatus { UNKNOWN, IDLE, BUSY }

    private val slotStatus = mutableMapOf<String, SlotStatus>()
    private var monitorRunning = false

    private val monitorRunnable = object : Runnable {
        override fun run() {
            if (!monitorRunning) return
            pollSlotStatus()
            handler.postDelayed(this, 5000)
        }
    }

    private fun startMonitor() {
        if (monitorRunning) return
        monitorRunning = true
        handler.post(monitorRunnable)
    }

    private fun stopMonitor() {
        monitorRunning = false
        handler.removeCallbacks(monitorRunnable)
    }

    private fun pollSlotStatus() {
        slots.forEach { slot ->
            val webView = webViews[slot.id] ?: return@forEach
            // Scan Auto Approve hanya untuk slot yang punya kategori aktif.
            if (store.anyAutoApproveEnabled(slot.id)) {
                scanAutoApprove(slot, webView)
            }
            evalJson(webView, JsSnippets.status()) { obj ->
                val newStatus = when {
                    obj == null || !obj.optBoolean("loaded") -> SlotStatus.UNKNOWN
                    obj.optBoolean("busy") -> SlotStatus.BUSY
                    else -> SlotStatus.IDLE
                }
                val old = slotStatus[slot.id] ?: SlotStatus.UNKNOWN
                if (newStatus != old) {
                    slotStatus[slot.id] = newStatus
                    rebuildTabs()
                    if (old == SlotStatus.BUSY && newStatus == SlotStatus.IDLE &&
                        store.notifySlotDone
                    ) {
                        notifySlotDone(slot)
                    }
                    if (currentPage == Page.AKUN) showPage(Page.AKUN)
                }
            }
        }
    }

    private fun statusDot(slotId: String): String = when (slotStatus[slotId]) {
        SlotStatus.BUSY -> "🟡 "
        SlotStatus.IDLE -> "🟢 "
        else -> "⚪ "
    }

    private fun notifySlotDone(slot: Slot) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        "musenatix_monitor", "Status slot Musenatix",
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
            val openIntent = PendingIntent.getActivity(
                this, slot.id.hashCode(),
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, "musenatix_monitor")
            } else {
                @Suppress("DEPRECATION") Notification.Builder(this)
            }
            val notification = builder
                .setContentTitle("Slot ${slot.name} selesai / butuh perhatian")
                .setContentText("Indikator sibuk berhenti. Buka Musenatix untuk cek.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()
            manager.notify(slot.id.hashCode(), notification)
        } catch (e: Exception) {
            // Izin notifikasi belum diberikan / ditolak: diam, titik status tetap jalan.
        }
    }

    private var talkCancelled = false
    private var talkRunning = false

    private fun showTalk() {
        val layout = dialogLayout()
        val topicInput = dialogInput(
            "Topik diskusi. Mention @Nama membatasi peserta ke slot itu."
        ).apply {
            minLines = 2
            gravity = Gravity.TOP
        }
        layout.addView(topicInput)
        layout.addView(sectionLabel("Peserta (min. 2, kecuali mention):"))
        val checks = slots.map { slot ->
            slotCheckBox(slot).also { layout.addView(it) }
        }

        // Ruangan divisi: preset peserta.
        val rooms = store.loadRooms()
        if (rooms.isNotEmpty()) {
            layout.addView(sectionLabel("Ruangan divisi — ketuk untuk pakai, tahan untuk hapus:"))
            rooms.forEach { (name, ids) ->
                layout.addView(Button(this).apply {
                    text = name
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    background = roundedBg(Color.parseColor("#262626"))
                    setOnClickListener {
                        slots.forEachIndexed { i, slot -> checks[i].isChecked = slot.id in ids }
                        toast("Ruangan $name dipakai")
                    }
                    setOnLongClickListener {
                        val updated = store.loadRooms()
                        updated.remove(name)
                        store.saveRooms(updated)
                        toast("Ruangan $name dihapus")
                        true
                    }
                })
            }
        }
        val roomNameInput = dialogInput("Nama ruangan baru (opsional, dari peserta tercentang)")
        layout.addView(roomNameInput)

        val roundsInput = dialogInput("Putaran 1-3").apply {
            setText("1")
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        layout.addView(roundsInput)

        // Polling sederhana.
        layout.addView(sectionLabel(
            "Polling (opsional): isi pertanyaan + opsi pisah koma, lalu tombol Polling."
        ))
        val pollQuestion = dialogInput("Pertanyaan polling")
        layout.addView(pollQuestion)
        val pollOptions = dialogInput("Opsi, mis: Setuju, Tidak, Ragu")
        layout.addView(pollOptions)

        val transcript = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, 24, 0, 0)
            text = "Transkrip akan tampil di sini."
        }
        layout.addView(transcript)

        fun selectedParticipants(topic: String): List<Slot> {
            val mentioned = slots.filter { slot ->
                topic.contains("@" + slot.name, ignoreCase = true)
            }
            return if (mentioned.isNotEmpty()) mentioned
            else slots.filterIndexed { i, _ -> checks[i].isChecked }
        }

        fun maybeSaveRoom(participants: List<Slot>) {
            val name = roomNameInput.text.toString().trim()
            if (name.isNotBlank() && participants.isNotEmpty()) {
                val updated = store.loadRooms()
                updated[name] = participants.map { it.id }
                store.saveRooms(updated)
            }
        }

        val scroll = ScrollView(this).apply { addView(layout) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Muse Talk — diskusi antar-agen")
            .setView(scroll)
            .setPositiveButton("Mulai diskusi", null)
            .setNeutralButton("Polling", null)
            .setNegativeButton("Tutup") { _, _ -> talkCancelled = true }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val topic = topicInput.text.toString().trim()
                val participants = selectedParticipants(topic)
                val rounds = (roundsInput.text.toString().toIntOrNull() ?: 1).coerceIn(1, 3)
                if (topic.isBlank()) {
                    toast("Topik kosong")
                } else if (participants.size < 2) {
                    toast("Peserta minimal 2 slot (atau mention @Nama untuk 1 slot)")
                } else if (talkRunning) {
                    toast("Diskusi/polling lain sedang jalan")
                } else {
                    maybeSaveRoom(participants)
                    runDiscussion(topic, participants, rounds, transcript)
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val question = pollQuestion.text.toString().trim()
                val options = pollOptions.text.toString()
                    .split(",").map { it.trim() }.filter { it.isNotBlank() }
                val participants = selectedParticipants(question)
                if (question.isBlank() || options.size < 2) {
                    toast("Polling butuh pertanyaan + minimal 2 opsi")
                } else if (participants.isEmpty()) {
                    toast("Tidak ada peserta polling")
                } else if (talkRunning) {
                    toast("Diskusi/polling lain sedang jalan")
                } else {
                    maybeSaveRoom(participants)
                    runPolling(question, options, participants, transcript)
                }
            }
        }
        dialog.setOnDismissListener { if (talkRunning) talkCancelled = true }
        dialog.show()
    }

    private fun appendTranscript(view: TextView, line: String) {
        view.text = (view.text.toString() + "\n\n" + line).trim()
    }

    /**
     * Tunggu slot selesai: polling status tiap 3 dtk sampai idle setelah sempat sibuk,
     * atau balasan berubah dari snapshot awal. Timeout 5 menit. Batal via talkCancelled.
     */
    private fun waitSlotDone(
        slot: Slot,
        replyBefore: String?,
        deadlineMs: Long,
        sawBusy: Boolean,
        callback: (Boolean) -> Unit
    ) {
        if (talkCancelled) {
            callback(false)
            return
        }
        if (System.currentTimeMillis() > deadlineMs) {
            callback(false)
            return
        }
        val webView = webViews[slot.id]
        if (webView == null) {
            callback(false)
            return
        }
        evalJson(webView, JsSnippets.status()) { obj ->
            val busy = obj?.optBoolean("busy") == true
            val nowSawBusy = sawBusy || busy
            if (!busy && nowSawBusy) {
                // Beri jeda render balasan terakhir.
                handler.postDelayed({ callback(true) }, 2000)
            } else if (!busy && !nowSawBusy) {
                // Belum terlihat sibuk: cek apakah balasan sudah berubah.
                readLastReply(slot) { reply ->
                    if (reply != null && reply != replyBefore) {
                        callback(true)
                    } else {
                        handler.postDelayed(
                            { waitSlotDone(slot, replyBefore, deadlineMs, nowSawBusy, callback) },
                            3000
                        )
                    }
                }
            } else {
                handler.postDelayed(
                    { waitSlotDone(slot, replyBefore, deadlineMs, nowSawBusy, callback) },
                    3000
                )
            }
        }
    }

    private fun runDiscussion(
        topic: String,
        participants: List<Slot>,
        rounds: Int,
        transcript: TextView
    ) {
        talkRunning = true
        talkCancelled = false
        transcript.text = "Diskusi dimulai. Topik: $topic\nPeserta: " +
            participants.joinToString(", ") { it.name } + " • $rounds putaran"
        val turns = mutableListOf<Slot>()
        repeat(rounds) { turns.addAll(participants) }
        var lastReply: String? = null
        var lastSpeaker: String? = null

        fun finish(message: String) {
            talkRunning = false
            appendTranscript(transcript, message)
            copyToClipboard(transcript.text.toString())
            toast("Transkrip disalin ke clipboard")
        }

        fun turn(index: Int) {
            if (talkCancelled) {
                finish("Diskusi dibatalkan user.")
                return
            }
            if (index >= turns.size) {
                store.discussionCount = store.discussionCount + 1
                finish("Diskusi selesai (${turns.size} giliran).")
                return
            }
            val slot = turns[index]
            val prompt = if (index == 0) {
                "Diskusi tim Musenatix. Topik: $topic\n" +
                    "Kamu peserta pertama (${slot.name}). Beri pendapatmu ringkas dan jelas."
            } else {
                "Diskusi tim Musenatix. Topik: $topic\n" +
                    "Pendapat peserta sebelumnya:\n[$lastSpeaker]: $lastReply\n" +
                    "Kamu ${slot.name}. Tanggapi pendapat itu: setuju/tidak, alasan, dan usulanmu. Ringkas."
            }
            appendTranscript(transcript, "→ Mengirim ke ${slot.name}…")
            readLastReply(slot) { before ->
                sendToSlot(slot, prompt) { ok, msg ->
                    if (!ok) {
                        copyToClipboard(prompt)
                        finish(
                            "Berhenti: kirim ke ${slot.name} gagal ($msg). " +
                                "Prompt disalin ke clipboard untuk paste manual di slot itu."
                        )
                        return@sendToSlot
                    }
                    appendTranscript(transcript, "…menunggu ${slot.name} (maks 5 menit)")
                    waitSlotDone(
                        slot, before,
                        System.currentTimeMillis() + 5 * 60 * 1000, false
                    ) { done ->
                        if (!done) {
                            finish(
                                if (talkCancelled) "Diskusi dibatalkan saat menunggu ${slot.name}."
                                else "Berhenti: ${slot.name} tidak selesai dalam 5 menit. " +
                                    "Cek slot itu manual; transkrip sejauh ini di atas."
                            )
                            return@waitSlotDone
                        }
                        readLastReply(slot) { reply ->
                            if (reply.isNullOrBlank() || reply == before) {
                                finish(
                                    "Berhenti: balasan ${slot.name} tidak terbaca dari halaman " +
                                        "(DOM mungkin berubah). Buka slot ${slot.name} untuk baca manual; " +
                                        "tidak ada balasan yang dikarang."
                                )
                                return@readLastReply
                            }
                            val trimmed = reply.take(4000)
                            appendTranscript(transcript, "[${slot.name}]: $trimmed")
                            lastReply = trimmed
                            lastSpeaker = slot.name
                            turn(index + 1)
                        }
                    }
                }
            }
        }
        turn(0)
    }

    private fun runPolling(
        question: String,
        options: List<String>,
        participants: List<Slot>,
        transcript: TextView
    ) {
        talkRunning = true
        talkCancelled = false
        transcript.text = "Polling: $question\nOpsi: " + options.joinToString(" / ")
        val answers = mutableMapOf<String, String>() // slotName -> jawaban terbaca

        fun finish() {
            talkRunning = false
            val tally = options.associateWith { opt ->
                answers.values.count { it.contains(opt, ignoreCase = true) }
            }
            appendTranscript(
                transcript,
                "Hasil polling:\n" + tally.entries.joinToString("\n") { "• ${it.key}: ${it.value}" } +
                    "\nJawaban terbaca: ${answers.size}/${participants.size} peserta. " +
                    "Yang tidak terbaca tidak dihitung dan tidak dikarang."
            )
            copyToClipboard(transcript.text.toString())
        }

        fun ask(index: Int) {
            if (talkCancelled || index >= participants.size) {
                finish()
                return
            }
            val slot = participants[index]
            val prompt = "Polling tim Musenatix. Pertanyaan: $question\n" +
                "Pilih SATU opsi persis seperti tertulis: " + options.joinToString(", ") + "\n" +
                "Jawab dengan nama opsinya saja di baris pertama, lalu alasan singkat."
            appendTranscript(transcript, "→ Polling ke ${slot.name}…")
            readLastReply(slot) { before ->
                sendToSlot(slot, prompt) { ok, msg ->
                    if (!ok) {
                        appendTranscript(
                            transcript,
                            "✗ ${slot.name}: kirim gagal ($msg). Paste manual bila perlu; lanjut peserta berikut."
                        )
                        copyToClipboard(prompt)
                        ask(index + 1)
                        return@sendToSlot
                    }
                    waitSlotDone(
                        slot, before,
                        System.currentTimeMillis() + 5 * 60 * 1000, false
                    ) { done ->
                        if (!done) {
                            appendTranscript(transcript, "✗ ${slot.name}: timeout/batal, jawaban tidak terbaca.")
                            ask(index + 1)
                            return@waitSlotDone
                        }
                        readLastReply(slot) { reply ->
                            if (reply.isNullOrBlank() || reply == before) {
                                appendTranscript(
                                    transcript,
                                    "✗ ${slot.name}: jawaban tidak terbaca. Input manual: buka slotnya, " +
                                        "baca jawabannya sendiri."
                                )
                            } else {
                                answers[slot.name] = reply.take(1000)
                                appendTranscript(transcript, "[${slot.name}]: ${reply.take(500)}")
                            }
                            ask(index + 1)
                        }
                    }
                }
            }
        }
        ask(0)
    }

    private fun showApprovals() {
        toast("Memindai approval di semua slot…")
        val found = mutableListOf<Pair<Slot, String>>()
        var remaining = slots.size
        if (remaining == 0) return
        slots.forEach { slot ->
            val webView = webViews[slot.id]
            if (webView == null) {
                remaining--
                return@forEach
            }
            evalJson(webView, JsSnippets.approvalCards()) { obj ->
                val cards = obj?.optJSONArray("cards")
                if (cards != null) {
                    for (i in 0 until cards.length()) {
                        val card = cards.optJSONObject(i) ?: continue
                        found.add(slot to card.optString("text").take(160))
                    }
                }
                remaining--
                if (remaining == 0) {
                    if (found.isEmpty()) {
                        toast("Tidak ada tombol approval terdeteksi di slot mana pun.")
                    } else {
                        val labels = found.map { "${it.first.name}: ${it.second}" }.toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("Approval menunggu (${found.size}) — tap untuk buka slotnya")
                            .setItems(labels) { _, which ->
                                // Hanya membuka slot asal. Keputusan tetap tap manual user di sana,
                                // kecuali kategori Auto Approve slot itu memang diaktifkan user.
                                openSlot(found[which].first.id)
                                toast("Buka slot ${found[which].first.name} — setujui/tolak manual di sana.")
                            }
                            .setNegativeButton("Tutup", null)
                            .show()
                    }
                }
            }
        }
    }

    // ---------- v4: Stok KontenHub read-only ----------

    private fun showKontenHubStock() {
        val token = store.kontenhubToken
        if (token.isBlank()) {
            toast("Token KontenHub belum diisi. Isi di Pengaturan dulu.")
            return
        }
        toast("Mengambil stok KontenHub (read-only)…")
        Net.getAsync("https://kontenhub.nlink.web.id/api/queue", token) { result ->
            handler.post {
                when {
                    result.error != null ->
                        toast("Gagal jaringan KontenHub: ${result.error}")
                    result.code == 401 || result.code == 403 ->
                        toast("Token KontenHub ditolak (HTTP ${result.code}). Cek token di Pengaturan.")
                    result.code !in 200..299 ->
                        toast("KontenHub menjawab HTTP ${result.code}.")
                    else -> showStockDialog(result.body)
                }
            }
        }
    }

    private fun showStockDialog(body: String) {
        val jobs = mutableListOf<JSONObject>()
        try {
            val trimmed = body.trim()
            val arr: JSONArray? = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val obj = JSONObject(trimmed)
                    obj.optJSONArray("jobs") ?: obj.optJSONArray("queue")
                        ?: obj.optJSONArray("data") ?: obj.optJSONArray("items")
                }
                else -> null
            }
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { jobs.add(it) }
                }
            }
        } catch (e: Exception) {
            toast("Respons KontenHub tidak terbaca sebagai daftar job.")
            return
        }
        val interesting = jobs.filter { job ->
            val status = job.optString("status").lowercase()
            status.contains("queue") || status.contains("pending") ||
                status.contains("scheduled") || status.isBlank()
        }
        val text = if (interesting.isEmpty()) {
            "Tidak ada job queued/pending. Total job terbaca: ${jobs.size}."
        } else {
            interesting.take(50).joinToString("\n\n") { job ->
                val title = job.optString("title")
                    .ifBlank { job.optString("name") }
                    .ifBlank { job.optString("caption").take(60) }
                    .ifBlank { "(tanpa judul)" }
                val dest = job.optString("destination")
                    .ifBlank { job.optString("target") }
                    .ifBlank { job.optString("channel") }
                val whenAt = job.optString("scheduled_at")
                    .ifBlank { job.optString("schedule") }
                    .ifBlank { job.optString("publish_at") }
                    .ifBlank { job.optString("run_at") }
                val status = job.optString("status")
                "• $title" +
                    (if (dest.isNotBlank()) "\n  → $dest" else "") +
                    (if (whenAt.isNotBlank()) "\n  🕐 $whenAt" else "") +
                    (if (status.isNotBlank()) "\n  [$status]" else "")
            }
        }
        val view = TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("Stok KontenHub — queued/pending (${interesting.size})")
            .setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton("Tutup", null)
            .show()
    }

    // ---------- v4: Transfer teks/skill antar slot ----------

    private fun showTransfer() {
        if (slots.size < 2) {
            toast("Butuh minimal 2 slot untuk transfer.")
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val names = slots.map { it.name }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        layout.addView(sectionLabel("Dari slot:"))
        val sourceSpinner = Spinner(this).apply {
            this.adapter = adapter
            minimumHeight = dp(48)
        }
        layout.addView(sourceSpinner)
        layout.addView(sectionLabel("Ke slot:"))
        val destSpinner = Spinner(this).apply {
            this.adapter = adapter
            setSelection(1)
            minimumHeight = dp(48)
        }
        layout.addView(destSpinner)
        val input = dialogInput(
            "Teks/skill yang ditransfer (kosongkan lalu ambil balasan terakhir sumber)"
        ).apply {
            minLines = 4
            gravity = Gravity.TOP
        }
        layout.addView(input)
        layout.addView(Button(this).apply {
            text = "Ambil balasan terakhir slot sumber"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            setOnClickListener {
                val source = slots[sourceSpinner.selectedItemPosition]
                readLastReply(source) { reply ->
                    if (reply.isNullOrBlank()) {
                        toast("Balasan terakhir ${source.name} tidak terbaca. Salin manual dari slotnya.")
                    } else {
                        input.setText(reply.take(8000))
                        toast("Balasan ${source.name} dimuat ke teks transfer.")
                    }
                }
            }
        })
        val scroll = ScrollView(this).apply { addView(layout) }
        AlertDialog.Builder(this)
            .setTitle("Transfer teks/skill antar slot")
            .setView(scroll)
            .setPositiveButton("Kirim ke tujuan") { _, _ ->
                val source = slots[sourceSpinner.selectedItemPosition]
                val dest = slots[destSpinner.selectedItemPosition]
                val text = input.text.toString().trim()
                if (text.isBlank()) {
                    toast("Teks transfer kosong")
                } else if (source.id == dest.id) {
                    toast("Slot sumber dan tujuan sama")
                } else {
                    val payload = "[Transfer dari ${source.name} via Musenatix]\n$text"
                    sendToSlot(dest, payload) { ok, msg ->
                        if (ok) {
                            toast("Transfer terkirim ke ${dest.name}")
                        } else {
                            copyToClipboard(payload)
                            toast("Transfer ke ${dest.name} gagal ($msg). Teks disalin — paste manual di slot itu.")
                        }
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun checkUpdate() {
        toast("Mengecek update di GitHub…")
        Net.getAsync("https://api.github.com/repos/androbuddiesgit/musenatix/releases/latest") { result ->
            handler.post {
                when {
                    result.error != null ->
                        toast("Cek update gagal jaringan: ${result.error}")
                    result.code == 404 ->
                        toast("Belum ada Release di repo musenatix. Update lewat artifact Actions seperti biasa.")
                    result.code !in 200..299 ->
                        toast("GitHub menjawab HTTP ${result.code}.")
                    else -> {
                        try {
                            val obj = JSONObject(result.body)
                            val tag = obj.optString("tag_name").trim().removePrefix("v")
                            val url = obj.optString("html_url")
                            val current = try {
                                packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
                            } catch (e: Exception) {
                                "0"
                            }
                            if (tag.isBlank()) {
                                toast("Release ada tapi tag versi kosong.")
                            } else if (compareVersions(tag, current) > 0) {
                                var apkUrl = ""
                                var apkName = "musenatix-$tag.apk"
                                val assets = obj.optJSONArray("assets")
                                if (assets != null) {
                                    for (i in 0 until assets.length()) {
                                        val asset = assets.optJSONObject(i) ?: continue
                                        val name = asset.optString("name")
                                        if (name.endsWith(".apk", ignoreCase = true)) {
                                            apkUrl = asset.optString("browser_download_url")
                                            apkName = name
                                            break
                                        }
                                    }
                                }
                                AlertDialog.Builder(this)
                                    .setTitle("Update tersedia: $tag")
                                    .setMessage(
                                        "Versi sekarang $current." +
                                            if (apkUrl.isNotBlank()) {
                                                " Unduh APK langsung ke Download/Musenatix, lalu instal manual."
                                            } else {
                                                " Release tidak punya asset APK; buka halaman Release."
                                            }
                                    )
                                    .setPositiveButton(
                                        if (apkUrl.isNotBlank()) "Unduh APK" else "Buka Release"
                                    ) { _, _ ->
                                        if (apkUrl.isNotBlank()) {
                                            val slot = slots.firstOrNull { it.id == activeSlotId }
                                                ?: slots.first()
                                            startHttpDownload(
                                                slot, apkUrl, null,
                                                "attachment; filename=\"$apkName\"",
                                                "application/vnd.android.package-archive",
                                                null
                                            )
                                        } else {
                                            openExternal(Uri.parse(url))
                                        }
                                    }
                                    .setNegativeButton("Nanti", null)
                                    .show()
                            } else {
                                toast("Sudah versi terbaru ($current). Release terakhir: $tag.")
                            }
                        } catch (e: Exception) {
                            toast("Respons GitHub tidak terbaca.")
                        }
                    }
                }
            }
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }



    // ---------- Auto Approve: klasifikasi + pagar keras ----------

    /** Kata pagar keras: kartu mengandung ini TIDAK PERNAH auto-approve. */
    private val hardGuardWords = listOf(
        "bayar", "pembayaran", "payment", "checkout", "pay now", "purchase",
        "beli", "harga", "price", "top up", "topup", "berlangganan", "subscribe",
        "transfer dana", "transfer uang", "kirim uang", "send money", "wallet",
        "hapus", "delete", "remove file", "wipe", "format disk", "permanen",
        "permanent", "password", "kata sandi", "otp", "kode verifikasi",
        "verification code", "kode otp", "pin", "login", "sign in", "masuk akun"
    )

    private fun classifyApproval(text: String): String? {
        val low = text.lowercase()
        fun has(vararg words: String) = words.any { low.contains(it) }
        return when {
            has(
                "jalankan", "run command", "terminal", "shell", "exec",
                "perintah", "command", "bash", "script"
            ) -> "command"
            has(
                "tulis", "edit file", "ubah file", "write", "modify", "create file",
                "buat file", "simpan file", "save file", "overwrite"
            ) -> "write_file"
            has(
                "baca", "read file", "lihat file", "open file", "buka file",
                "view file", "read the"
            ) -> "read_file"
            has(
                "kirim pesan", "send message", "email", "whatsapp", "posting",
                "post to", "kirim ke", "send to"
            ) -> "send_message"
            has(
                "browser", "jaringan", "network", "akses situs", "fetch",
                "http", "url", "download", "unduh", "website", "internet"
            ) -> "network"
            else -> null // kategori tidak jelas: tidak pernah auto-approve
        }
    }

    private val recentlyAutoApproved = mutableMapOf<String, Long>()

    private fun scanAutoApprove(slot: Slot, webView: WebView) {
        evalJson(webView, JsSnippets.approvalCards()) { obj ->
            val cards = obj?.optJSONArray("cards") ?: return@evalJson
            for (i in 0 until cards.length()) {
                val card = cards.optJSONObject(i) ?: continue
                val text = card.optString("text").trim()
                if (text.isBlank()) continue
                val low = text.lowercase()
                // Pagar keras dulu, sebelum kategori apa pun.
                if (hardGuardWords.any { low.contains(it) }) continue
                val category = classifyApproval(text) ?: continue
                if (!store.autoApproveEnabled(slot.id, category)) continue
                val key = slot.id + "|" + text.take(160).hashCode()
                val now = System.currentTimeMillis()
                val last = recentlyAutoApproved[key] ?: 0L
                if (now - last < 60_000) continue
                recentlyAutoApproved[key] = now
                val needle = text.take(120)
                evalJson(webView, JsSnippets.clickApproval(needle)) { click ->
                    if (click?.optBoolean("ok") == true) {
                        store.addAutoApproveLog(
                            AutoApproveEntry(now, slot.name, category, text.take(300))
                        )
                        store.recordActivity()
                        toast(
                            "Auto Approve ${slot.name}: " +
                                AutoApproveCategories.label(category, store.language == "en")
                        )
                    }
                }
                break // satu kartu per siklus scan, hindari klik beruntun
            }
        }
    }

    // ---------- Proxy: terapkan mengikuti slot dibuka ----------

    /**
     * Terapkan konfigurasi proxy slot ini sebagai proxy GLOBAL aktif.
     * AndroidX ProxyController global; ini bukan per-slot simultan.
     * Slot tanpa proxy aktif -> proxy global dimatikan (atau proxy global lama
     * dari pengaturan v2 bila pernah diisi).
     */
    private fun applyProxyForSlot(slot: Slot) {
        val proxy = ProxyStore.load(this, slot.id)
        val rule = when {
            proxy.isUsable() -> {
                val scheme = if (proxy.type == "socks5") "socks5" else "http"
                "$scheme://${proxy.host}:${proxy.port}"
            }
            store.proxyHostPort.isNotBlank() -> store.proxyHostPort
            else -> ""
        }
        applyProxyRule(rule, slot)
    }

    private fun applyProxyRule(rule: String, slot: Slot?) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            return
        }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            if (rule.isBlank()) {
                ProxyController.getInstance().clearProxyOverride(executor) { }
            } else {
                val config = ProxyConfig.Builder()
                    .addProxyRule(rule)
                    .addBypassRule("localhost")
                    .build()
                ProxyController.getInstance().setProxyOverride(config, executor) { }
            }
        } catch (e: Exception) {
            toast(
                t("Proxy gagal diterapkan: ", "Proxy failed to apply: ") +
                    (e.message ?: "") +
                    if (slot != null) " (${slot.name})" else ""
            )
        }
    }

    // ---------- Helper UI dasar ----------

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun roundedBg(color: Int, radiusDp: Int = 10): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun parseColorSafe(hex: String): Int =
        try { Color.parseColor(hex) } catch (e: Exception) { Color.parseColor("#FFD60A") }

    private fun smallButton(label: String, desc: String, onClick: () -> Unit): Button {
        val p = palette()
        return Button(this).apply {
            text = label
            contentDescription = desc
            isAllCaps = false
            textSize = 13f
            maxLines = 1
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setTextColor(p.fg)
            background = roundedBg(p.card, 24).apply { setStroke(dp(1), p.border) }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            setOnClickListener { onClick() }
        }
    }

    private fun actionButton(label: String, onClick: () -> Unit): Button {
        val p = palette()
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            setPadding(dp(2), dp(6), dp(2), dp(6))
            setTextColor(p.fg)
            background = roundedBg(p.card, 24).apply { setStroke(dp(1), p.border) }
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            setOnClickListener { onClick() }
        }
    }

    private fun dialogLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(8))
    }

    private fun sectionLabel(label: String): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.parseColor("#FFD60A"))
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun dialogInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#BDBDBD"))
        textSize = 16f
        minHeight = dp(48)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#1E1E1E"))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.parseColor("#424242"))
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(4), 0, dp(4)) }
    }

    private fun slotCheckBox(slot: Slot): CheckBox = CheckBox(this).apply {
        text = slot.name
        setTextColor(Color.WHITE)
        textSize = 16f
        isChecked = true
        minHeight = dp(48)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        buttonTintList = ColorStateList.valueOf(Color.parseColor("#FFD60A"))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /**
     * Keyboard tidak boleh menutupi composer. Android 11+: padding bawah root
     * mengikuti tinggi keyboard; di bawah itu adjustResize manifest bekerja.
     */
    private fun applyKeyboardInsets(root: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
            view.setPadding(bars.left, bars.top, bars.right, maxOf(ime, bars.bottom))
            insets
        }
        root.post { root.requestApplyInsets() }
    }

    private fun requestLegacyStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_STORAGE
            )
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_NOTIFICATIONS
                )
            }
        }
    }

    private fun restartKeepAliveIfNeeded() {
        if (store.keepAliveEnabled) {
            KeepAliveService.start(this, slots.size)
        }
        requestNotificationPermissionIfNeeded()
        if (currentPage == Page.AKUN) showPage(Page.AKUN)
    }

    companion object {
        private const val HOME_URL = "https://muse.ai"
        private const val REQUEST_FILE_CHOOSER = 1001
        private const val REQUEST_NOTIFICATIONS = 1002
        private const val REQUEST_STORAGE = 1003
    }
}
