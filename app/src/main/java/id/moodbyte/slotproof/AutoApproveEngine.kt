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


/** Auto Approve per kategori+slot, default mati, pagar keras pembayaran/hapus/password/OTP. */

internal fun MainActivity.classifyApproval(text: String): String? {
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

internal fun MainActivity.scanAutoApprove(slot: Slot, webView: WebView) {
    if (destroyed || slot.id in approvalScanInFlight || slot.id in approvalClickInFlight) return
    approvalScanInFlight.add(slot.id)
    evalJson(webView, JsSnippets.approvalCards()) { obj ->
        approvalScanInFlight.remove(slot.id)
        if (destroyed || webViews[slot.id] !== webView) return@evalJson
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
            approvalClickInFlight.add(slot.id)
            evalJson(webView, JsSnippets.clickApproval(needle)) { click ->
                approvalClickInFlight.remove(slot.id)
                if (destroyed) return@evalJson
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
