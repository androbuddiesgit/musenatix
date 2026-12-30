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


/** Halaman Sesi: tab hangat, mode hemat RAM, cookie per slot. */

internal fun MainActivity.buildSesiPage(): View {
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
        addView(TextView(self).apply {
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
    tabCard.addView(bodyText(
        t("Mode hemat RAM — batas tab hangat: ", "RAM saver — warm tab limit: ") +
            if (store.maxWarmTabs > 0) "${webViews.size}/${store.maxWarmTabs}"
            else t("tanpa batas", "unlimited") +
            t(". Tab tertua ditutup otomatis, cookie tetap.",
              ". Oldest tab auto-closes, cookies kept.")
    ))
    val limitRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    listOf(0 to t("Tanpa batas", "Unlimited"), 2 to "Maks 2", 3 to "Maks 3", 4 to "Maks 4")
        .forEach { (limit, label) ->
            limitRow.addView(choiceButton(label, store.maxWarmTabs == limit) {
                store.maxWarmTabs = limit
                activeSlotId?.let { enforceWarmLimit(it) }
                showPage(Page.SESI)
            })
        }
    tabCard.addView(limitRow)
    slots.forEach { slot ->
        val warm = webViews.containsKey(slot.id)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            addView(TextView(self).apply {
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
        addView(TextView(self).apply {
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
            addView(TextView(self).apply {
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
internal fun MainActivity.closeWarmTab(slot: Slot, silent: Boolean = false) {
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
    warmOrder.remove(slot.id)
    rebuildTabs()
    if (!silent) toast(t(
        "Tab ${slot.name} ditutup. Cookie login tetap tersimpan.",
        "${slot.name} tab closed. Login cookies kept."
    ))
}

// ---------- Halaman Pengaturan ----------
