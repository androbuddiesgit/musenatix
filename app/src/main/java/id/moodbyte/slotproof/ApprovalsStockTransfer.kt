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


/** Approval terpusat, stok KontenHub, transfer skill. */

internal fun MainActivity.showApprovals() {
    toast("Memindai approval di semua slot…")
    val found = mutableListOf<Pair<Slot, String>>()
    var remaining = slots.size
    if (remaining == 0) return
    slots.forEach { slot ->
        val webView = webViews[slot.id]
        if (webView == null) {
            remaining--
            return@forEach
        }
        evalJson(webView, JsSnippets.approvalCards()) { obj ->
            val cards = obj?.optJSONArray("cards")
            if (cards != null) {
                for (i in 0 until cards.length()) {
                    val card = cards.optJSONObject(i) ?: continue
                    found.add(slot to card.optString("text").take(160))
                }
            }
            remaining--
            if (remaining == 0) {
                if (found.isEmpty()) {
                    toast("Tidak ada tombol approval terdeteksi di slot mana pun.")
                } else {
                    val labels = found.map { "${it.first.name}: ${it.second}" }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("Approval menunggu (${found.size}) — tap untuk putuskan")
                        .setItems(labels) { _, which ->
                            showApprovalDecision(found[which].first, found[which].second)
                        }
                        .setNeutralButton("Log approval") { _, _ -> showAutoApproveLog() }
                        .setNegativeButton("Tutup", null)
                        .show()
                }
            }
        }
    }
}

// ---------- v4: Stok KontenHub read-only ----------

internal fun MainActivity.showKontenHubStock() {
    val token = store.kontenhubToken
    if (token.isBlank()) {
        toast("Token KontenHub belum diisi. Isi di Pengaturan dulu.")
        return
    }
    toast("Mengambil stok KontenHub (read-only)…")
    Net.getAsync("https://kontenhub.nlink.web.id/api/queue", token) { result ->
        handler.post {
            when {
                result.error != null ->
                    toast("Gagal jaringan KontenHub: ${result.error}")
                result.code == 401 || result.code == 403 ->
                    toast("Token KontenHub ditolak (HTTP ${result.code}). Cek token di Pengaturan.")
                result.code !in 200..299 ->
                    toast("KontenHub menjawab HTTP ${result.code}.")
                else -> showStockDialog(result.body)
            }
        }
    }
}

internal fun MainActivity.showStockDialog(body: String) {
    val jobs = mutableListOf<JSONObject>()
    try {
        val trimmed = body.trim()
        val arr: JSONArray? = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("jobs") ?: obj.optJSONArray("queue")
                    ?: obj.optJSONArray("data") ?: obj.optJSONArray("items")
            }
            else -> null
        }
        if (arr != null) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { jobs.add(it) }
            }
        }
    } catch (e: Exception) {
        toast("Respons KontenHub tidak terbaca sebagai daftar job.")
        return
    }
    fun statusOf(job: JSONObject) = job.optString("status").lowercase()
    val waitingAcc = jobs.filter {
        val s = statusOf(it); s.contains("pending") || s.contains("approval") || s.contains("review")
    }
    val ready = jobs.filter {
        val s = statusOf(it)
        s.contains("queue") || s.contains("scheduled") || s.contains("ready")
    }
    val aired = jobs.filter {
        val s = statusOf(it)
        s.contains("posted") || s.contains("published") || s.contains("done") ||
            s.contains("live") || s.contains("success")
    }
    val grouped = (waitingAcc + ready + aired).toSet()
    val other = jobs.filter { it !in grouped }
    fun jobLine(job: JSONObject): String {
            val title = job.optString("title")
                .ifBlank { job.optString("name") }
                .ifBlank { job.optString("caption").take(60) }
                .ifBlank { "(tanpa judul)" }
            val dest = job.optString("destination")
                .ifBlank { job.optString("target") }
                .ifBlank { job.optString("channel") }
            val whenAt = job.optString("scheduled_at")
                .ifBlank { job.optString("schedule") }
                .ifBlank { job.optString("publish_at") }
                .ifBlank { job.optString("run_at") }
            val status = job.optString("status")
        return "• $title" +
            (if (dest.isNotBlank()) "\n  → $dest" else "") +
            (if (whenAt.isNotBlank()) "\n  🕐 $whenAt" else "") +
            (if (status.isNotBlank()) "\n  [$status]" else "")
    }
    fun section(title: String, list: List<JSONObject>): String =
        "\n\n== $title (${list.size}) ==\n" +
            if (list.isEmpty()) "(kosong)"
            else list.take(30).joinToString("\n\n") { jobLine(it) }
    val text = "Total job terbaca: ${jobs.size}. Status yang tidak dikenal " +
        "masuk kelompok lain — tidak dikarang." +
        section("Menunggu ACC", waitingAcc) +
        section("Siap tayang", ready) +
        section("Sudah tayang", aired) +
        section("Status lain / tidak jelas", other)
    val view = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(dp(20), dp(16), dp(20), dp(8))
    }
    AlertDialog.Builder(this)
        .setTitle("Stok Konten — papan status")
        .setView(ScrollView(this).apply { addView(view) })
        .setPositiveButton("Tutup", null)
        .show()
}

// ---------- v4: Transfer teks/skill antar slot ----------

internal fun MainActivity.showTransfer() {
    if (slots.size < 2) {
        toast("Butuh minimal 2 slot untuk transfer.")
        return
    }
    val layout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(8))
    }
    val names = slots.map { it.name }
    val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names).apply {
        setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
    }
    layout.addView(sectionLabel("Dari slot:"))
    val sourceSpinner = Spinner(this).apply {
        this.adapter = adapter
        minimumHeight = dp(48)
    }
    layout.addView(sourceSpinner)
    layout.addView(sectionLabel("Ke slot:"))
    val destSpinner = Spinner(this).apply {
        this.adapter = adapter
        setSelection(1)
        minimumHeight = dp(48)
    }
    layout.addView(destSpinner)
    val input = dialogInput(
        "Teks/skill yang ditransfer (kosongkan lalu ambil balasan terakhir sumber)"
    ).apply {
        minLines = 4
        gravity = Gravity.TOP
    }
    layout.addView(input)
    layout.addView(Button(this).apply {
        text = "Ambil balasan terakhir slot sumber"
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = roundedBg(Color.parseColor("#262626"))
        setOnClickListener {
            val source = slots[sourceSpinner.selectedItemPosition]
            readLastReply(source) { reply ->
                if (reply.isNullOrBlank()) {
                    toast("Balasan terakhir ${source.name} tidak terbaca. Salin manual dari slotnya.")
                } else {
                    input.setText(reply.take(8000))
                    toast("Balasan ${source.name} dimuat ke teks transfer.")
                }
            }
        }
    })
    layout.addView(Button(this).apply {
        text = "Pilih file skill dari HP…"
        isAllCaps = false
        minHeight = dp(48)
        setTextColor(Color.WHITE)
        background = roundedBg(Color.parseColor("#262626"))
        setOnClickListener {
            skillFromId = slots[sourceSpinner.selectedItemPosition].id
            skillToId = slots[destSpinner.selectedItemPosition].id
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_SKILL_FILE)
            } catch (e: Exception) {
                toast("Tidak bisa membuka pemilih file")
            }
        }
    })
    val registry = store.skillTransfers()
    if (registry.isNotEmpty()) {
        layout.addView(sectionLabel("Skill pernah ditransfer:"))
        layout.addView(bodyText(registry.takeLast(10).reversed().joinToString("\n") {
            "• ${it.fileName} (${it.fromSlot} → ${it.toSlot}) [${it.status}]"
        }, 12f))
    }
    val scroll = ScrollView(this).apply { addView(layout) }
    AlertDialog.Builder(this)
        .setTitle("Transfer teks/skill antar slot")
        .setView(scroll)
        .setPositiveButton("Kirim ke tujuan") { _, _ ->
            val source = slots[sourceSpinner.selectedItemPosition]
            val dest = slots[destSpinner.selectedItemPosition]
            val text = input.text.toString().trim()
            if (text.isBlank()) {
                toast("Teks transfer kosong")
            } else if (source.id == dest.id) {
                toast("Slot sumber dan tujuan sama")
            } else {
                val payload = "[Transfer dari ${source.name} via MetaMuse]\n$text"
                sendToSlot(dest, payload) { ok, msg ->
                    if (ok) {
                        store.addSkillTransfer(SkillTransferEntry(
                            System.currentTimeMillis(), "teks-transfer",
                            source.name, dest.name, "terkirim sebagai teks"
                        ))
                        toast("Transfer terkirim ke ${dest.name}")
                    } else {
                        copyToClipboard(payload)
                        toast("Transfer ke ${dest.name} gagal ($msg). Teks disalin — paste manual di slot itu.")
                    }
                }
            }
        }
        .setNegativeButton("Batal", null)
        .show()
}

/**
 * Keputusan approval terpusat: Setuju/Tolak mengklik tombol di slot ASAL,
 * hanya atas tap user di dialog ini. Satu klik per slot (anti klik ganda),
 * tercatat di log yang sama dengan Auto Approve.
 */
internal fun MainActivity.showApprovalDecision(slot: Slot, cardText: String) {
    AlertDialog.Builder(this)
        .setTitle("Approval — ${slot.name}")
        .setMessage(cardText)
        .setPositiveButton("Setuju") { _, _ -> clickApprovalDecision(slot, cardText, true) }
        .setNegativeButton("Tolak") { _, _ -> clickApprovalDecision(slot, cardText, false) }
        .setNeutralButton("Buka slot") { _, _ -> openSlot(slot.id) }
        .show()
}

internal fun MainActivity.clickApprovalDecision(slot: Slot, cardText: String, approve: Boolean) {
    val webView = webViews[slot.id]
    if (webView == null) { toast("Slot ${slot.name} tertutup."); openSlot(slot.id); return }
    if (slot.id in approvalClickInFlight) { toast("Klik approval ${slot.name} masih jalan."); return }
    approvalClickInFlight.add(slot.id)
    val js = if (approve) JsSnippets.clickApproval(cardText.take(120))
        else JsSnippets.clickDeny(cardText.take(120))
    evalJson(webView, js) { click ->
        approvalClickInFlight.remove(slot.id)
        if (destroyed) return@evalJson
        val ok = click?.optBoolean("ok") == true
        store.addAutoApproveLog(AutoApproveEntry(
            System.currentTimeMillis(), slot.name,
            if (approve) "manual_setuju" else "manual_tolak",
            cardText.take(300) + if (ok) "" else " [klik gagal]"
        ))
        if (ok) {
            toast((if (approve) "Disetujui" else "Ditolak") + " di slot ${slot.name}")
        } else {
            toast("Tombol tidak ketemu di ${slot.name} — putuskan manual di slotnya.")
            openSlot(slot.id)
        }
    }
}

/**
 * File skill dipilih user: file teks <=200 KB dikirim isinya sebagai teks
 * ke composer slot tujuan (jujur: bukan lampiran file asli — composer
 * Muse tidak bisa dilampiri otomatis dari sini). File biner/besar:
 * disimpan ke Download/MetaMuse + instruksi upload manual. Semua tercatat
 * di registry lokal.
 */
internal fun MainActivity.handleSkillFileResult(resultCode: Int, data: Intent?) {
    val uri = data?.data
    if (resultCode != android.app.Activity.RESULT_OK || uri == null) return
    val from = slots.firstOrNull { it.id == skillFromId }
    val to = slots.firstOrNull { it.id == skillToId }
    if (from == null || to == null || from.id == to.id) {
        toast("Pilih slot sumber dan tujuan yang berbeda dulu, lalu ulangi pilih file.")
        return
    }
    downloadExecutor.execute {
        var fileName = "skill"
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && idx >= 0) {
                    fileName = cursor.getString(idx) ?: fileName
                }
            }
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw Exception("file tidak terbaca")
            val isText = bytes.size <= 200 * 1024 &&
                bytes.none { it == 0.toByte() }
            if (isText) {
                val payload = "[Skill $fileName dari ${from.name} via MetaMuse]\n" +
                    String(bytes, Charsets.UTF_8)
                handler.post {
                    if (destroyed) return@post
                    sendToSlot(to, payload) { ok, msg ->
                        store.addSkillTransfer(SkillTransferEntry(
                            System.currentTimeMillis(), fileName, from.name, to.name,
                            if (ok) "isi teks terkirim" else "gagal: $msg"
                        ))
                        toast(
                            if (ok) "Isi $fileName terkirim sebagai teks ke ${to.name}"
                            else "Kirim $fileName gagal ($msg). Salin manual."
                        )
                        if (!ok) copyToClipboard(payload)
                    }
                }
            } else {
                val saved = Downloads.saveBytes(
                    this, Downloads.sanitizeFileName(fileName), null, bytes
                )
                store.addSkillTransfer(SkillTransferEntry(
                    System.currentTimeMillis(), fileName, from.name, to.name,
                    "fallback manual: ${saved.displayPath}"
                ))
                handler.post {
                    if (destroyed) return@post
                    toast(
                        "$fileName biner/terlalu besar untuk composer. Tersimpan di " +
                            "${saved.displayPath} — buka slot ${to.name}, lampirkan manual " +
                            "lewat tombol + di composer."
                    )
                    openSlot(to.id)
                }
            }
        } catch (e: Exception) {
            store.addSkillTransfer(SkillTransferEntry(
                System.currentTimeMillis(), fileName, from.name, to.name,
                "gagal: ${e.message ?: e.javaClass.simpleName}"
            ))
            handler.post {
                if (!destroyed) toast("Transfer file gagal: ${e.message ?: "tidak terbaca"}")
            }
        }
    }
}
