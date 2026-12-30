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


/** Proxy per slot (konfigurasi) diterapkan sebagai proxy global mengikuti slot aktif — jujur teknis, bukan simultan. */

internal fun MainActivity.showProxyEditor(slot: Slot) {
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
            self,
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
                    ProxyStore.save(self, slot.id, candidate)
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

internal fun MainActivity.showProxyImport() {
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

internal fun MainActivity.showAssignPreset(preset: SlotProxy) {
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

/**
 * Terapkan konfigurasi proxy slot ini sebagai proxy GLOBAL aktif.
 * AndroidX ProxyController global; ini bukan per-slot simultan.
 * Slot tanpa proxy aktif -> proxy global dimatikan (atau proxy global lama
 * dari pengaturan v2 bila pernah diisi).
 */
internal fun MainActivity.applyProxyForSlot(slot: Slot) {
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

internal fun MainActivity.applyProxyRule(rule: String, slot: Slot?) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
        return
    }
    val executor = downloadExecutor // pool bersama terbatas, tidak bocor per apply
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
