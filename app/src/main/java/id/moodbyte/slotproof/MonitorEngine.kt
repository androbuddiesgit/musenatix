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


/** Polling status slot + notifikasi slot selesai (deep-link). */

internal fun MainActivity.startMonitor() {
    if (monitorRunning) return
    monitorRunning = true
    handler.post(monitorRunnable)
}

internal fun MainActivity.stopMonitor() {
    monitorRunning = false
    handler.removeCallbacks(monitorRunnable)
}

internal fun MainActivity.pollSlotStatus() {
    slots.forEach { slot ->
        val webView = webViews[slot.id] ?: return@forEach
        // Scan Auto Approve hanya untuk slot yang punya kategori aktif.
        if (store.anyAutoApproveEnabled(slot.id)) {
            scanAutoApprove(slot, webView)
        }
        evalJson(webView, JsSnippets.status()) { obj ->
            if (destroyed) return@evalJson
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

internal fun MainActivity.statusDot(slotId: String): String = when (slotStatus[slotId]) {
    SlotStatus.BUSY -> "🟡 "
    SlotStatus.IDLE -> "🟢 "
    else -> "⚪ "
}

internal fun MainActivity.notifySlotDone(slot: Slot) {
    try {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    "musenatix_monitor", "Status slot MetaMuse",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, slot.id.hashCode(),
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("slot_id", slot.id)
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
            .setContentText("Indikator sibuk berhenti. Buka MetaMuse untuk cek.")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(slot.id.hashCode(), notification)
    } catch (e: Exception) {
        // Izin notifikasi belum diberikan / ditolak: diam, titik status tetap jalan.
    }
}
