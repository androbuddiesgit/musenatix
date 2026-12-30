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


/** Tema, palet, wallpaper, dan komponen UI bersama. */

internal val MainActivity.self: MainActivity get() = this

internal data class Palette(
    val bgColors: IntArray,
    val card: Int,
    val cardSolid: Int,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
    val border: Int
)

internal fun MainActivity.palette(): Palette {
    val dark = store.darkMode
    val accent = when (store.themeName) {
        "obsidian" -> Color.parseColor("#FFD60A")
        "smooth" -> Color.parseColor("#4CC9F0")
        else -> Color.parseColor("#8B5CF6")
    }
    val bg = wallpaperColors(store.wallpaper, dark)
    return if (dark) Palette(
        bgColors = bg,
        card = Color.argb(46, 255, 255, 255),
        cardSolid = Color.parseColor("#1C1C22"),
        fg = Color.WHITE,
        muted = Color.parseColor("#C9C9D4"),
        accent = accent,
        onAccent = Color.WHITE,
        border = Color.argb(70, 255, 255, 255)
    ) else Palette(
        bgColors = bg,
        card = Color.argb(200, 255, 255, 255),
        cardSolid = Color.WHITE,
        fg = Color.parseColor("#14141A"),
        muted = Color.parseColor("#44444F"),
        accent = accent,
        onAccent = Color.WHITE,
        border = Color.argb(60, 0, 0, 0)
    )
}

internal fun MainActivity.wallpaperColors(name: String, dark: Boolean): IntArray {
    val pair = when (name) {
        "fajar" -> "#2B1B4D" to "#B3541E"
        "sirkuit" -> "#050510" to "#0E3A5D"
        "sutra" -> "#1B1035" to "#5B2A86"
        "bulan" -> "#070B1E" to "#1D2B53"
        "kota" -> "#0A0A18" to "#123B4F"
        "prisma" -> "#120826" to "#0B4F4A"
        "obsidian" -> "#000000" to "#171717"
        "smooth" -> "#101418" to "#1B2733"
        else -> "#1E1040" to "#063B3F" // aurora
    }
    return if (dark) {
        intArrayOf(Color.parseColor(pair.first), Color.parseColor(pair.second), Color.parseColor(pair.first))
    } else {
        intArrayOf(Color.parseColor("#F2F0FA"), Color.parseColor("#E3EEF5"), Color.parseColor("#F7F3EA"))
    }
}

internal val MainActivity.wallpaperChoices get() = listOf(
    "aurora" to ("Aurora" to "Aurora"),
    "fajar" to ("Fajar Tenang" to "Calm Dawn"),
    "sirkuit" to ("Sirkuit Neon" to "Neon Circuit"),
    "sutra" to ("Sutra" to "Silk"),
    "bulan" to ("Bulan" to "Moon"),
    "kota" to ("Kota Malam" to "Night City"),
    "prisma" to ("Prisma" to "Prism"),
    "obsidian" to ("Obsidian" to "Obsidian"),
    "smooth" to ("Smooth" to "Smooth")
)

internal fun MainActivity.t(id: String, en: String): String = if (store.language == "en") en else id

// ---------- Lifecycle ----------

internal fun MainActivity.pageScroll(content: LinearLayout): ScrollView = ScrollView(this).apply {
    isFillViewport = true
    addView(content)
}

internal fun MainActivity.pageColumn(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(16), dp(16), dp(16), dp(24))
}

internal fun MainActivity.pageTitle(title: String, subtitle: String): LinearLayout {
    val p = palette()
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(self).apply {
            text = title
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.fg)
            letterSpacing = 0.04f
        })
        addView(TextView(self).apply {
            text = subtitle
            textSize = 12f
            setTextColor(p.muted)
            letterSpacing = 0.12f
            setPadding(0, dp(2), 0, dp(14))
        })
    }
}

internal fun MainActivity.card(): LinearLayout {
    val p = palette()
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(p.card, dp(20)).apply { setStroke(dp(1), p.border) }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(6), 0, dp(6)) }
    }
}

internal fun MainActivity.cardTitle(text: String): TextView {
    val p = palette()
    return TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(p.fg)
        setPadding(0, 0, 0, dp(6))
    }
}

internal fun MainActivity.bodyText(text: String, size: Float = 13f): TextView {
    val p = palette()
    return TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(p.muted)
        setLineSpacing(0f, 1.25f)
    }
}

internal fun MainActivity.primaryButton(label: String, onClick: () -> Unit): Button {
    val p = palette()
    return Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        minHeight = dp(52)
        minWidth = 0
        minimumWidth = 0
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Color.parseColor("#14141A"))
        background = roundedBg(Color.WHITE, dp(28))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        setOnClickListener { onClick() }
    }
}

internal fun MainActivity.ghostButton(label: String, onClick: () -> Unit): Button {
    val p = palette()
    return Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        minHeight = dp(52)
        minWidth = 0
        minimumWidth = 0
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(p.fg)
        background = roundedBg(p.card, dp(28)).apply { setStroke(dp(1), p.border) }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        setOnClickListener { onClick() }
    }
}

internal fun MainActivity.fullButton(label: String, onClick: () -> Unit): Button =
    ghostButton(label, onClick).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(4), 0, dp(4)) }
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }

// ---------- Halaman Akun ----------

internal fun MainActivity.choiceButton(label: String, selected: Boolean, onClick: () -> Unit): Button {
    val p = palette()
    return Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        if (selected) {
            background = roundedBg(Color.WHITE, dp(22))
            setTextColor(Color.parseColor("#14141A"))
            typeface = Typeface.DEFAULT_BOLD
        } else {
            background = roundedBg(p.card, dp(22)).apply { setStroke(dp(1), p.border) }
            setTextColor(p.fg)
        }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { onClick() }
    }
}

internal fun MainActivity.bodyTextDark(text: String): TextView = TextView(this).apply {
    this.text = text
    setTextColor(Color.parseColor("#E0E0E0"))
    textSize = 13f
    setLineSpacing(0f, 1.25f)
    setPadding(0, dp(4), 0, dp(8))
}

// ---------- Halaman slot (browser) ----------

internal fun MainActivity.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

internal fun MainActivity.roundedBg(color: Int, radiusDp: Int = 10): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

internal fun MainActivity.parseColorSafe(hex: String): Int =
    try { Color.parseColor(hex) } catch (e: Exception) { Color.parseColor("#FFD60A") }

internal fun MainActivity.smallButton(label: String, desc: String, onClick: () -> Unit): Button {
    val p = palette()
    return Button(this).apply {
        text = label
        contentDescription = desc
        isAllCaps = false
        textSize = 13f
        maxLines = 1
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        setTextColor(p.fg)
        background = roundedBg(p.card, 24).apply { setStroke(dp(1), p.border) }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        setOnClickListener { onClick() }
    }
}

internal fun MainActivity.actionButton(label: String, onClick: () -> Unit): Button {
    val p = palette()
    return Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 12f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        setPadding(dp(2), dp(6), dp(2), dp(6))
        setTextColor(p.fg)
        background = roundedBg(p.card, 24).apply { setStroke(dp(1), p.border) }
        layoutParams = LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        setOnClickListener { onClick() }
    }
}

internal fun MainActivity.dialogLayout(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(20), dp(16), dp(20), dp(8))
}

internal fun MainActivity.sectionLabel(label: String): TextView = TextView(this).apply {
    text = label
    setTextColor(Color.parseColor("#FFD60A"))
    textSize = 15f
    typeface = Typeface.DEFAULT_BOLD
    setPadding(0, dp(16), 0, dp(4))
}

internal fun MainActivity.dialogInput(hintText: String): EditText = EditText(this).apply {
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

internal fun MainActivity.slotCheckBox(slot: Slot): CheckBox = CheckBox(this).apply {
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

/**
 * Keyboard tidak boleh menutupi composer. Android 11+: padding bawah root
 * mengikuti tinggi keyboard; di bawah itu adjustResize manifest bekerja.
 */
internal fun MainActivity.applyKeyboardInsets(root: View) {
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

internal fun MainActivity.toast(msg: String) =
    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

internal fun MainActivity.copyToClipboard(text: String) {
    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MetaMuse", text))
}
