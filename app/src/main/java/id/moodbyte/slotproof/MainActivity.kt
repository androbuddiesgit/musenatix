package id.moodbyte.slotproof

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.DownloadListener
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
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Musenatix v2.0: multi-slot Muse + Broadcast/Monitor/Talk/Operasional dalam satu aplikasi.
 * Tiap slot = WebView dengan Profile AndroidX WebKit terpisah (sesi terisolasi).
 * Tanpa kredensial di kode; user login sendiri di tiap slot.
 */
class MainActivity : Activity() {

    private lateinit var store: SlotStore
    private val slots = mutableListOf<Slot>()
    private val webViews = linkedMapOf<String, WebView>() // slotId -> WebView
    private var activeSlotId: String? = null
    private var multiProfileSupported = false

    private lateinit var tabRow: LinearLayout
    private lateinit var container: FrameLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorBanner: LinearLayout
    private lateinit var errorText: TextView
    private val loadingSlots = mutableSetOf<String>()
    private val slotErrors = mutableMapOf<String, String>()

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val handler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SlotStore(this)
        slots.addAll(store.load())
        multiProfileSupported =
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0A"))
        }

        statusText = TextView(this).apply {
            textSize = 11f
            setPadding(dp(12), dp(6), dp(12), dp(2))
        }
        root.addView(statusText)
        refreshStatusText()

        // Baris tab: tab slot bisa scroll + tombol reload + pengaturan.
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tabScroll = HorizontalScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            isHorizontalScrollBarEnabled = false
        }
        tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabScroll.addView(tabRow)
        topBar.addView(tabScroll)
        topBar.addView(smallButton("↻", "Muat ulang slot aktif") { activeWebView()?.reload() })
        topBar.addView(smallButton("⚙", "Pengaturan") { showSettings() })
        root.addView(topBar)

        // Baris aksi: 5 tombol sama lebar memenuhi layar, label utuh tidak
        // terpotong dan tidak perlu digeser (dulu Transfer kepotong di kanan).
        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(actionButton("Siaran") { showBroadcast() })
        actionRow.addView(actionButton("Diskusi") { showTalk() })
        actionRow.addView(actionButton("Approval") { showApprovals() })
        actionRow.addView(actionButton("Stok") { showKontenHubStock() })
        actionRow.addView(actionButton("Transfer") { showTransfer() })
        root.addView(actionRow)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)
            )
        }
        root.addView(progressBar)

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
            addView(smallButton("Coba lagi", "Coba muat ulang") {
                activeSlotId?.let { slotErrors.remove(it) }
                refreshLoadUi()
                activeWebView()?.reload()
            })
        }
        root.addView(errorBanner)

        container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(container)
        setContentView(root)
        // Insets WAJIB setelah setContentView: dipasang sebelumnya, padding
        // status bar tidak teraplikasi dan teks status menimpa jam (screenshot user).
        applyKeyboardInsets(root)

        slots.forEach { ensureWebView(it) }
        rebuildTabs()
        val initial = slots.firstOrNull { it.id == store.activeSlotId } ?: slots.first()
        showSlot(initial.id)

        if (store.keepAliveEnabled) {
            KeepAliveService.start(this, slots.size)
        }
        applyProxy(store.proxyHostPort, silent = true)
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

    // ---------- UI dasar ----------

    private fun refreshStatusText() {
        if (multiProfileSupported) {
            statusText.text = "Sesi tiap slot terpisah"
            statusText.setTextColor(Color.parseColor("#9E9E9E"))
        } else {
            statusText.text = "PERINGATAN: HP ini tidak mendukung sesi terpisah — " +
                "semua slot berbagi cookie/login yang sama!"
            statusText.setTextColor(Color.parseColor("#FF5252"))
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun roundedBg(color: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(10).toFloat()
    }

    /** Progress bar + banner error mengikuti slot aktif saja. */
    private fun refreshLoadUi() {
        if (!::progressBar.isInitialized) return
        val id = activeSlotId
        progressBar.visibility =
            if (id != null && id in loadingSlots) View.VISIBLE else View.GONE
        val err = id?.let { slotErrors[it] }
        if (err.isNullOrBlank()) {
            errorBanner.visibility = View.GONE
        } else {
            errorText.text = "Halaman gagal dimuat: $err"
            errorBanner.visibility = View.VISIBLE
        }
    }

    /**
     * Keyboard tidak boleh menutupi kolom input chat WebView.
     * Android 11+: edge-to-edge manual, padding bawah root mengikuti tinggi
     * keyboard (IME) sehingga container WebView menyusut dan composer
     * muse.ai tetap terlihat di atas keyboard. Di bawah itu adjustResize
     * dari manifest yang bekerja.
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

    private fun smallButton(label: String, desc: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            contentDescription = desc
            isAllCaps = false
            textSize = 16f
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    /** Tombol aksi utama: lebar sama rata, target sentuh penuh, label utuh. */
    private fun actionButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            maxLines = 1
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            setPadding(dp(2), dp(6), dp(2), dp(6))
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            setOnClickListener { onClick() }
        }
    }

    // ---------- Komponen dialog (kontras tinggi di tema gelap) ----------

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

    /** Input dialog: latar gelap membulat, teks putih, hint abu terang terbaca. */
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

    /** Checkbox slot: label nama WAJIB terbaca, satu baris penuh target sentuh. */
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

    private fun rebuildTabs() {
        tabRow.removeAllViews()
        slots.forEach { slot ->
            val active = slot.id == activeSlotId
            val button = Button(this).apply {
                text = statusDot(slot.id) + slot.name
                isAllCaps = false
                textSize = 15f
                minHeight = dp(48)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                if (active) typeface = Typeface.DEFAULT_BOLD
                if (active) {
                    background = roundedBg(parseColorSafe(slot.colorHex))
                    setTextColor(Color.BLACK)
                } else {
                    background = roundedBg(Color.parseColor("#262626"))
                    setTextColor(parseColorSafe(slot.colorHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
                setOnClickListener { showSlot(slot.id) }
                setOnLongClickListener {
                    showSlotActions(slot)
                    true
                }
            }
            tabRow.addView(button)
        }
        val addButton = Button(this).apply {
            text = "+ Slot"
            isAllCaps = false
            textSize = 14f
            minHeight = dp(48)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = roundedBg(Color.parseColor("#262626"))
            setTextColor(Color.parseColor("#FFD60A"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
            setOnClickListener { showAddSlot() }
        }
        tabRow.addView(addButton)
    }

    private fun parseColorSafe(hex: String): Int =
        try { Color.parseColor(hex) } catch (e: Exception) { Color.parseColor("#FFD60A") }

    private fun activeWebView(): WebView? = activeSlotId?.let { webViews[it] }

    private fun showSlot(slotId: String) {
        activeSlotId = slotId
        store.activeSlotId = slotId
        webViews.forEach { (id, webView) ->
            if (id == slotId) {
                webView.visibility = View.VISIBLE
                webView.onResume()
            } else {
                webView.visibility = View.GONE
                // SENGAJA tidak onPause(): itu membekukan timer JS slot background,
                // broadcast/monitor/Talk ke slot non-aktif akan mati. Sesi + JS tetap hidup;
                // harga: baterai/RAM lebih besar, mode jaga hidup tetap opsional.
            }
        }
        rebuildTabs()
        refreshLoadUi()
    }

    // ---------- WebView per slot ----------

    @SuppressLint("SetJavaScriptEnabled")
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
        }
        webView.webViewClient = SlotWebViewClient(slot.id)
        webView.webChromeClient = SlotChromeClient(slot.id)
        webView.setDownloadListener(SlotDownloadListener())
        webView.visibility = View.GONE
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

    private inner class SlotWebViewClient(private val slotId: String) : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            loadingSlots.add(slotId)
            slotErrors.remove(slotId)
            refreshLoadUi()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            loadingSlots.remove(slotId)
            refreshLoadUi()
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

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val uri = request.url
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") {
                // intent:, mailto:, tel:, whatsapp:, dll -> aplikasi sistem.
                return openExternal(uri)
            }
            val host = uri.host?.lowercase() ?: return false
            return if (isInternalHost(host)) {
                false // tetap di dalam slot (Muse + login Meta)
            } else {
                openExternal(uri)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
            val uri = Uri.parse(url)
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return openExternal(uri)
            val host = uri.host?.lowercase() ?: return false
            return if (isInternalHost(host)) false else openExternal(uri)
        }

        private fun isInternalHost(host: String): Boolean {
            val internal = listOf(
                "muse.ai", "meta.ai", "meta.com", "facebook.com",
                "fb.com", "instagram.com", "threads.net", "whatsapp.com"
            )
            return internal.any { host == it || host.endsWith(".$it") }
        }

        private fun openExternal(uri: Uri): Boolean {
            return try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                true
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Tidak ada aplikasi untuk membuka link ini",
                    Toast.LENGTH_SHORT
                ).show()
                true
            }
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

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams
        ): Boolean {
            // Batalkan callback lama yang belum dijawab.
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
                    "Tidak bisa membuka pemilih file",
                    Toast.LENGTH_SHORT
                ).show()
                false
            }
        }
    }

    private inner class SlotDownloadListener : DownloadListener {
        override fun onDownloadStart(
            url: String,
            userAgent: String,
            contentDisposition: String,
            mimeType: String,
            contentLength: Long
        ) {
            try {
                val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val request = DownloadManager.Request(Uri.parse(url)).apply {
                    setMimeType(mimeType)
                    addRequestHeader("User-Agent", userAgent)
                    // Cookie slot aktif supaya unduhan terautentikasi tetap jalan.
                    val cookie = if (multiProfileSupported) {
                        val slot = slots.firstOrNull { it.id == activeSlotId }
                        slot?.let {
                            ProfileStore.getInstance()
                                .getProfile(it.profileName)?.cookieManager?.getCookie(url)
                        }
                    } else {
                        CookieManager.getInstance().getCookie(url)
                    }
                    if (!cookie.isNullOrBlank()) addRequestHeader("Cookie", cookie)
                    setTitle(fileName)
                    setDescription("Mengunduh dari Musenatix")
                    setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    )
                    setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS, fileName
                    )
                }
                val manager = getSystemService(DownloadManager::class.java)
                manager.enqueue(request)
                Toast.makeText(
                    this@MainActivity,
                    "Mengunduh $fileName ke folder Download",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Unduhan gagal dimulai",
                    Toast.LENGTH_SHORT
                ).show()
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
                showSlot(slot.id)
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
            showSlot(slots.first().id)
        } else {
            rebuildTabs()
        }
        restartKeepAliveIfNeeded()
    }

    // ---------- Pengaturan ----------

    private fun showSettings() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }

        val keepAliveSwitch = Switch(this).apply {
            text = "Jaga slot tetap hidup"
            setTextColor(Color.WHITE)
            textSize = 16f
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
        }
        layout.addView(keepAliveSwitch)
        layout.addView(TextView(this).apply {
            text = "Notifikasi persisten + wake lock supaya sesi tidak mudah mati " +
                "saat aplikasi diminimize. Memakai baterai lebih banyak."
            setTextColor(Color.parseColor("#BDBDBD"))
            textSize = 12f
            setPadding(0, 4, 0, 24)
        })

        layout.addView(TextView(this).apply {
            text = "Slot (${slots.size}) — ketuk untuk kelola"
            setTextColor(Color.parseColor("#FFD60A"))
            textSize = 15f
            setPadding(0, 8, 0, 8)
        })
        slots.forEach { slot ->
            layout.addView(Button(this).apply {
                text = "● ${slot.name}"
                isAllCaps = false
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(parseColorSafe(slot.colorHex))
                background = roundedBg(Color.parseColor("#262626"))
                setOnClickListener { showSlotActions(slot) }
            })
        }
        layout.addView(Button(this).apply {
            text = "+ Tambah slot"
            isAllCaps = false
            setTextColor(Color.parseColor("#FFD60A"))
            background = roundedBg(Color.parseColor("#262626"))
            setOnClickListener { showAddSlot() }
        })

        // v4: token KontenHub (read-only), proxy global, statistik, cek IP/update.
        layout.addView(TextView(this).apply {
            text = "KontenHub (stok read-only)"
            setTextColor(Color.parseColor("#FFD60A"))
            textSize = 15f
            setPadding(0, 24, 0, 8)
        })
        val tokenInput = dialogInput(
            if (store.kontenhubToken.isBlank()) "Token KontenHub"
            else "Token tersimpan (••••) — isi untuk ganti, kosongkan untuk hapus"
        ).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(tokenInput)
        layout.addView(Button(this).apply {
            text = "Simpan token KontenHub"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            setOnClickListener {
                store.kontenhubToken = tokenInput.text.toString()
                tokenInput.setText("")
                toast(if (store.kontenhubToken.isBlank()) "Token KontenHub dihapus"
                      else "Token KontenHub tersimpan")
            }
        })

        layout.addView(TextView(this).apply {
            text = "Proxy global WebView (BUKAN per slot — API AndroidX memang global)"
            setTextColor(Color.parseColor("#FFD60A"))
            textSize = 15f
            setPadding(0, 24, 0, 8)
        })
        val proxyInput = dialogInput("host:port, kosong = mati").apply {
            setText(store.proxyHostPort)
        }
        layout.addView(proxyInput)
        layout.addView(Button(this).apply {
            text = "Terapkan proxy global"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            setOnClickListener {
                store.proxyHostPort = proxyInput.text.toString()
                applyProxy(store.proxyHostPort, silent = false)
            }
        })
        layout.addView(Button(this).apply {
            text = "Cek IP publik"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            setOnClickListener { checkIp() }
        })
        layout.addView(Button(this).apply {
            text = "Cek update (GitHub Release)"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#262626"))
            setOnClickListener { checkUpdate() }
        })

        layout.addView(TextView(this).apply {
            val perSlot = slots.joinToString("\n") {
                "• ${it.name}: ${store.sentCount(it.id)} pesan terkirim"
            }
            text = "\nStatistik lokal\n" +
                "Broadcast: ${store.broadcastCount} • Diskusi selesai: ${store.discussionCount}\n" +
                perSlot
            setTextColor(Color.parseColor("#BDBDBD"))
            textSize = 12f
            setPadding(0, 24, 0, 0)
        })

        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: Exception) {
            "?"
        }
        layout.addView(TextView(this).apply {
            text = "\nMusenatix versi $versionName\n" +
                if (multiProfileSupported) {
                    "MULTI_PROFILE: supported"
                } else {
                    "MULTI_PROFILE: NOT supported — isolasi sesi tidak terjamin"
                }
            setTextColor(Color.parseColor("#BDBDBD"))
            textSize = 12f
            setPadding(0, 24, 0, 0)
        })

        val scroll = ScrollView(this).apply { addView(layout) }
        AlertDialog.Builder(this)
            .setTitle("Pengaturan")
            .setView(scroll)
            .setPositiveButton("Tutup", null)
            .show()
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
        applyProxy(store.proxyHostPort, silent = true)
        requestNotificationPermissionIfNeeded()
    }

    // ---------- Lifecycle ----------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val webView = activeWebView()
        if (webView != null && webView.canGoBack()) {
            webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        talkCancelled = true
        stopMonitor()
        handler.removeCallbacksAndMessages(null)
        // Kalau mode jaga hidup aktif, service tetap jalan walau activity ditutup.
        webViews.values.forEach { it.destroy() }
        webViews.clear()
        super.onDestroy()
    }

    // ---------- Util injeksi & clipboard ----------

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

    // ---------- v2: Monitor status ----------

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
                    if (old == SlotStatus.BUSY && newStatus == SlotStatus.IDLE) {
                        notifySlotDone(slot)
                    }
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

    // ---------- v3: Muse Talk ----------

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

    // ---------- v4: Approval terpusat (baca saja, tidak pernah klik) ----------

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
            evalJson(webView, JsSnippets.scanApprovals()) { obj ->
                val items = obj?.optJSONArray("items")
                if (items != null) {
                    for (i in 0 until items.length()) {
                        found.add(slot to items.optString(i))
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
                                // Hanya membuka slot asal. Keputusan tetap tap manual user di sana.
                                showSlot(found[which].first.id)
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

    // ---------- v4: Proxy global + cek IP + cek update ----------

    private fun applyProxy(hostPort: String, silent: Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            if (!silent) toast("HP/WebView ini tidak mendukung proxy override.")
            return
        }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            if (hostPort.isBlank()) {
                ProxyController.getInstance().clearProxyOverride(executor) {
                    if (!silent) handler.post { toast("Proxy global dimatikan.") }
                }
            } else {
                val config = ProxyConfig.Builder()
                    .addProxyRule(hostPort)
                    .addBypassRule("localhost")
                    .build()
                ProxyController.getInstance().setProxyOverride(config, executor) {
                    if (!silent) handler.post { toast("Proxy global aktif: $hostPort (semua slot).") }
                }
            }
        } catch (e: Exception) {
            if (!silent) toast("Proxy gagal diterapkan: ${e.message}")
        }
    }

    private fun checkIp() {
        toast("Mengecek IP publik…")
        Net.getAsync("https://api.ipify.org?format=json") { result ->
            handler.post {
                if (result.error != null || result.code !in 200..299) {
                    toast("Cek IP gagal: ${result.error ?: "HTTP ${result.code}"}")
                } else {
                    val ip = try {
                        JSONObject(result.body).optString("ip")
                    } catch (e: Exception) {
                        result.body.trim()
                    }
                    toast(
                        "IP publik aplikasi: $ip\n" +
                            "Catatan: ini IP jalur aplikasi; proxy WebView global mungkin " +
                            "membuat IP slot berbeda."
                    )
                }
            }
        }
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
                                AlertDialog.Builder(this)
                                    .setTitle("Update tersedia: $tag")
                                    .setMessage("Versi sekarang $current. Buka halaman download?")
                                    .setPositiveButton("Buka download") { _, _ ->
                                        try {
                                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                        } catch (e: Exception) {
                                            toast("Tidak bisa membuka browser.")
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


    companion object {
        private const val HOME_URL = "https://muse.ai"
        private const val REQUEST_FILE_CHOOSER = 1001
        private const val REQUEST_NOTIFICATIONS = 1002
    }
}
