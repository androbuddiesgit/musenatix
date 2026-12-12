package id.moodbyte.slotproof

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Musenatix v1: multi-slot Muse dalam satu aplikasi.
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

    private var filePathCallback: ValueCallback<Array<Uri>>? = null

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
            textSize = 12f
            setPadding(24, 14, 24, 6)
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
        topBar.addView(smallButton("↻") { activeWebView()?.reload() })
        topBar.addView(smallButton("⚙") { showSettings() })
        root.addView(topBar)

        container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(container)
        setContentView(root)

        slots.forEach { ensureWebView(it) }
        rebuildTabs()
        val initial = slots.firstOrNull { it.id == store.activeSlotId } ?: slots.first()
        showSlot(initial.id)

        if (store.keepAliveEnabled) {
            KeepAliveService.start(this, slots.size)
        }
    }

    // ---------- UI dasar ----------

    private fun refreshStatusText() {
        if (multiProfileSupported) {
            statusText.text = "MULTI_PROFILE: supported — tiap slot sesi terpisah"
            statusText.setTextColor(Color.parseColor("#FFD60A"))
        } else {
            statusText.text = "MULTI_PROFILE: NOT supported — PERINGATAN: isolasi sesi " +
                "TIDAK terjamin di HP ini, semua slot berbagi cookie!"
            statusText.setTextColor(Color.parseColor("#FF5252"))
        }
    }

    private fun smallButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1A1A1A"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    private fun rebuildTabs() {
        tabRow.removeAllViews()
        slots.forEach { slot ->
            val active = slot.id == activeSlotId
            val button = Button(this).apply {
                text = slot.name
                isAllCaps = false
                textSize = 14f
                if (active) {
                    setBackgroundColor(parseColorSafe(slot.colorHex))
                    setTextColor(Color.BLACK)
                } else {
                    setBackgroundColor(Color.parseColor("#1A1A1A"))
                    setTextColor(parseColorSafe(slot.colorHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(6, 6, 6, 6) }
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
            setBackgroundColor(Color.parseColor("#1A1A1A"))
            setTextColor(Color.parseColor("#FFD60A"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(6, 6, 6, 6) }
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
                // WebView tidak dihancurkan; di-pause saja supaya sesi tetap hidup.
                // Kalau slot banyak (>5), pause ini juga yang menjaga RAM/baterai.
                webView.onPause()
            }
        }
        rebuildTabs()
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
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
        }
        webView.webViewClient = SlotWebViewClient()
        webView.webChromeClient = SlotChromeClient()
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

    private inner class SlotWebViewClient : WebViewClient() {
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

    private inner class SlotChromeClient : WebChromeClient() {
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
        val input = EditText(this).apply {
            hint = "Nama slot, mis. Agen Baru"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        AlertDialog.Builder(this)
            .setTitle("Tambah slot")
            .setView(input)
            .setPositiveButton("Tambah") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "Slot ${slots.size + 1}" }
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
        val input = EditText(this).apply {
            setText(slot.name)
            setSelection(slot.name.length)
            setTextColor(Color.WHITE)
        }
        AlertDialog.Builder(this)
            .setTitle("Ganti nama slot")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank()) {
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
                "Cookie dan storage slot ini saja yang dihapus. " +
                    "Slot ini akan logout; slot lain tidak terpengaruh."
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
            setPadding(48, 24, 48, 24)
        }

        val keepAliveSwitch = Switch(this).apply {
            text = "Jaga slot tetap hidup"
            setTextColor(Color.WHITE)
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
            setTextColor(Color.GRAY)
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
                setBackgroundColor(Color.parseColor("#1A1A1A"))
                setOnClickListener { showSlotActions(slot) }
            })
        }
        layout.addView(Button(this).apply {
            text = "+ Tambah slot"
            isAllCaps = false
            setTextColor(Color.parseColor("#FFD60A"))
            setBackgroundColor(Color.parseColor("#1A1A1A"))
            setOnClickListener { showAddSlot() }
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
            setTextColor(Color.GRAY)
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
        // Kalau mode jaga hidup aktif, service tetap jalan walau activity ditutup.
        webViews.values.forEach { it.destroy() }
        webViews.clear()
        super.onDestroy()
    }

    companion object {
        private const val HOME_URL = "https://muse.ai"
        private const val REQUEST_FILE_CHOOSER = 1001
        private const val REQUEST_NOTIFICATIONS = 1002
    }
}
