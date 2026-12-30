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


/** Halaman Pengaturan + cek update + izin. */

internal fun MainActivity.buildPengaturanPage(): View {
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
            addView(View(self).apply {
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
            addView(TextView(self).apply {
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
                KeepAliveService.start(self, slots.size)
            } else {
                KeepAliveService.stop(self)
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
                t("MetaMuse sudah dibebaskan.", "MetaMuse is already exempt.")
            } else {
                t(
                    "masih dibatasi. Android atau HyperOS bisa tetap menutup slot hangat. " +
                        "Di HyperOS juga aktifkan Mulai otomatis untuk MetaMuse di Pengaturan, " +
                        "Aplikasi, MetaMuse, dan kunci aplikasinya di layar recent.",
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
        "\n" + t("Tentang MetaMuse", "About MetaMuse") + " • " +
            t("Versi", "Version") + " $versionName\n" +
            if (multiProfileSupported) {
                "MULTI_PROFILE: supported"
            } else {
                "MULTI_PROFILE: NOT supported — " +
                    t("isolasi sesi tidak terjamin", "session isolation not guaranteed")
            }
    ))
    col.addView(opsCard)

    val backupCard = card()
    backupCard.addView(cardTitle(t("Backup / Restore Konfigurasi", "Config Backup / Restore")))
    backupCard.addView(bodyText(t(
        "JSON berisi metadata slot (tanpa cookie/password), ruangan, tema, " +
            "proxy tanpa password, dan setting Auto Approve. Token KontenHub " +
            "tidak ikut. Restore menggabungkan: slot yang belum ada ditambah, " +
            "yang sudah ada diperbarui nama/warnanya, sesi login tidak disentuh.",
        "JSON with slot metadata (no cookies/passwords), rooms, theme, proxy " +
            "without passwords, and Auto Approve settings. KontenHub token is " +
            "excluded. Restore merges; login sessions are untouched."
    )))
    backupCard.addView(fullButton(t("Export backup JSON…", "Export backup JSON…")) {
        startBackupExport()
    })
    backupCard.addView(fullButton(t("Import / restore JSON…", "Import / restore JSON…")) {
        startBackupImport()
    })
    col.addView(backupCard)
    return pageScroll(col)
}

internal fun MainActivity.isBatteryExempt(): Boolean {
    return try {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(packageName)
    } catch (e: Exception) {
        false
    }
}

internal fun MainActivity.requestBatteryExemption() {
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

internal fun MainActivity.isVpnActive(): Boolean {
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

internal fun MainActivity.checkUpdate() {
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
                                            " Unduh APK langsung ke Download/MetaMuse, lalu instal manual."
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

internal fun MainActivity.compareVersions(a: String, b: String): Int {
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

internal fun MainActivity.requestLegacyStoragePermissionIfNeeded() {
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

internal fun MainActivity.requestNotificationPermissionIfNeeded() {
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

internal fun MainActivity.restartKeepAliveIfNeeded() {
    if (store.keepAliveEnabled) {
        KeepAliveService.start(this, slots.size)
    }
    requestNotificationPermissionIfNeeded()
    if (currentPage == Page.AKUN) showPage(Page.AKUN)
}
