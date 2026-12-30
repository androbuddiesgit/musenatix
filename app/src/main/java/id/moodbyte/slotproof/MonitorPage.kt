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


/** Halaman Monitor: ringkasan sesi, aktivitas, log. */

internal fun MainActivity.buildMonitorPage(): View {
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
        addView(TextView(self).apply {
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
    val aaLog = store.autoApproveLog()
    val dlLog = store.downloadLog()
    val perSlot = slots.joinToString("\n") { slot ->
        val last = store.lastActiveMs(slot.id)
        val lastText = if (last > 0) SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            .format(Date(last)) else "-"
        "• ${slot.name}: ${store.sentCount(slot.id)} " + t("terkirim", "sent") +
            " • auto-approve ${aaLog.count { it.slotName == slot.name }}" +
            " • unduh ✓${dlLog.count { it.slotName == slot.name && it.status == "Selesai" }}" +
            "/✗${dlLog.count { it.slotName == slot.name && it.status == "Gagal" }}" +
            " • " + t("terakhir aktif", "last active") + " $lastText"
    }
    statsCard.addView(bodyText(
        "Broadcast: ${store.broadcastCount} • " +
            t("Diskusi selesai", "Discussions done") + ": ${store.discussionCount}" +
            " • Polling: ${store.pollingCount}" +
            " • " + t("Aktivitas 7 hari", "7-day activity") +
            ": ${activityLast7Days().sum()}\n" + perSlot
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

internal fun MainActivity.statBox(label: String, value: String): LinearLayout {
    val p = palette()
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(p.card, dp(16)).apply { setStroke(dp(1), p.border) }
        setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        addView(TextView(self).apply {
            text = label
            textSize = 12f
            setTextColor(p.muted)
        })
        addView(TextView(self).apply {
            text = value
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.fg)
        })
    }
}

/** Jumlah aktivitas per hari, 7 hari terakhir (indeks 0 = 6 hari lalu). */
internal fun MainActivity.activityLast7Days(): List<Int> {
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

internal fun MainActivity.activityChart(): LinearLayout {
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
            addView(TextView(self).apply {
                text = count.toString()
                textSize = 11f
                setTextColor(p.muted)
                gravity = Gravity.CENTER
            })
            val barHeight = dp(6) + (dp(54) * count / max)
            addView(View(self).apply {
                background = roundedBg(p.accent, dp(6))
                layoutParams = LinearLayout.LayoutParams(dp(18), barHeight)
                    .apply { setMargins(0, dp(4), 0, dp(4)) }
            })
            addView(TextView(self).apply {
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

internal fun MainActivity.showAutoApproveLog() {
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

internal fun MainActivity.showDownloadLog() {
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

internal fun MainActivity.showDownloadEntryActions(entry: DownloadEntry) {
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
