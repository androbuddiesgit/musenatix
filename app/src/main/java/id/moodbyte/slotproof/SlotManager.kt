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


/** Kelola slot: tambah/ubah nama/warna/urutan/hapus/bersihkan data. */

internal fun MainActivity.showAddSlot() {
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

internal fun MainActivity.showSlotActions(slot: Slot) {
    val actions = arrayOf(
        "Ganti nama",
        "Ganti warna",
        "Naik urutan",
        "Turun urutan",
        "Hapus data slot ini",
        "Hapus slot"
    )
    AlertDialog.Builder(this)
        .setTitle(slot.name)
        .setItems(actions) { _, which ->
            when (which) {
                0 -> showRenameSlot(slot)
                1 -> showColorPicker(slot)
                2 -> moveSlot(slot, -1)
                3 -> moveSlot(slot, +1)
                4 -> confirmClearSlotData(slot)
                5 -> confirmDeleteSlot(slot)
            }
        }
        .show()
}

internal fun MainActivity.showRenameSlot(slot: Slot) {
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

internal fun MainActivity.showColorPicker(slot: Slot) {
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

internal fun MainActivity.confirmClearSlotData(slot: Slot) {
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

internal fun MainActivity.clearSlotData(slot: Slot) {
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

internal fun MainActivity.confirmDeleteSlot(slot: Slot) {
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

internal fun MainActivity.deleteSlot(slot: Slot) {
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
    warmOrder.remove(slot.id)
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

/** Geser urutan slot (tombol naik/turun), tersimpan permanen. */
internal fun MainActivity.moveSlot(slot: Slot, delta: Int) {
    val index = slots.indexOfFirst { it.id == slot.id }
    val target = index + delta
    if (index < 0 || target !in slots.indices) {
        toast(t("Slot sudah di ujung urutan", "Slot is already at the edge"))
        return
    }
    val other = slots[target]
    slots[target] = slot
    slots[index] = other
    store.save(slots)
    rebuildTabs()
    if (currentPage == Page.AKUN) showPage(Page.AKUN)
}
