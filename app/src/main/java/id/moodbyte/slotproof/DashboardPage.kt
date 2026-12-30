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


/** Halaman Akun: dashboard kartu slot. */

internal fun MainActivity.buildAkunPage(): View {
    val p = palette()
    val col = pageColumn()
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(LinearLayout(self).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(self).apply {
                text = "METAMUSE"
                textSize = 28f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.fg)
                letterSpacing = 0.03f
            })
            addView(TextView(self).apply {
                text = t("SEMUA AKUNMU, SATU TEMPAT", "ALL YOUR ACCOUNTS, ONE PLACE")
                textSize = 11f
                setTextColor(p.muted)
                letterSpacing = 0.14f
            })
        })
        addView(TextView(self).apply {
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

    // Pencarian cepat slot (nama mengandung teks, tanpa peduli huruf besar).
    val searchRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val searchInput = dialogInput(t("Cari slot…", "Search slots…")).apply {
        setText(slotSearchQuery)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    searchRow.addView(searchInput)
    searchRow.addView(smallButton(t("Cari", "Search"), t("Cari slot", "Search slots")) {
        slotSearchQuery = searchInput.text.toString().trim()
        showPage(Page.AKUN)
    })
    if (slotSearchQuery.isNotBlank()) {
        searchRow.addView(smallButton("✕", t("Hapus pencarian", "Clear search")) {
            slotSearchQuery = ""
            showPage(Page.AKUN)
        })
    }
    col.addView(searchRow)
    val visibleSlots = if (slotSearchQuery.isBlank()) slots
        else slots.filter { it.name.contains(slotSearchQuery, ignoreCase = true) }
    if (visibleSlots.isEmpty()) {
        col.addView(bodyText(t(
            "Tidak ada slot cocok dengan \"$slotSearchQuery\".",
            "No slot matches \"$slotSearchQuery\"."
        )))
    }

    // Kartu akun: grid 2 kolom atau list, sesuai pengaturan.
    if (store.gridMode) {
        var row: LinearLayout? = null
        val items: List<Slot?> = visibleSlots + listOf(null) // null = kartu tambah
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
        visibleSlots.forEach { slot ->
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

internal fun MainActivity.accountCard(slot: Slot): LinearLayout {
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
        addView(TextView(self).apply {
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
        addView(TextView(self).apply {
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

internal fun MainActivity.addAccountCard(): LinearLayout {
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
        addView(TextView(self).apply {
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
        addView(TextView(self).apply {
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

internal fun MainActivity.openSlot(slotId: String) {
    val slot = slots.firstOrNull { it.id == slotId } ?: return
    ensureWebView(slot)
    store.markActive(slot.id)
    store.totalOpened = store.totalOpened + 1
    store.recordActivity()
    showSlot(slotId)
    showPage(Page.SLOT)
}

// ---------- Halaman Monitor ----------
