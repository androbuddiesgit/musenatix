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


/** Broadcast, Muse Talk (diskusi/polling/mention/ruangan), kirim pesan ke slot. */

/** evaluateJavascript -> JSONObject hasil snippet (snippet selalu return JSON string). */
internal fun MainActivity.evalJson(webView: WebView, js: String, callback: (JSONObject?) -> Unit) {
    try {
        webView.evaluateJavascript(js) { raw ->
            if (destroyed) return@evaluateJavascript
            val obj = try {
                if (raw == null || raw == "null") null
                else JSONObject(JSONTokener(raw).nextValue() as String)
            } catch (e: Exception) {
                null
            }
            callback(obj)
        }
    } catch (e: Exception) {
        callback(null)
    }
}

/**
 * Kirim teks ke satu slot: isi composer -> jeda -> klik kirim.
 * Callback (sukses, pesan). Gagal di titik mana pun = sukses false,
 * pemanggil wajib fallback clipboard manual.
 */
internal fun MainActivity.sendToSlot(slot: Slot, text: String, callback: (Boolean, String) -> Unit) {
    val webView = webViews[slot.id]
    if (webView == null) {
        callback(false, "WebView slot belum ada")
        return
    }
    evalJson(webView, JsSnippets.fillComposer(text)) { fill ->
        if (fill?.optBoolean("ok") != true) {
            callback(false, fill?.optString("error") ?: "injeksi composer gagal")
            return@evalJson
        }
        handler.postDelayed({
            evalJson(webView, JsSnippets.clickSend()) { click ->
                if (click?.optBoolean("ok") == true) {
                    store.incrementSent(slot.id)
                    store.markActive(slot.id)
                    callback(true, "terkirim")
                } else {
                    callback(
                        false,
                        "teks terisi tapi tombol kirim tidak ketemu — tekan kirim manual di slot ${slot.name}"
                    )
                }
            }
        }, 450)
    }
}

internal fun MainActivity.readLastReply(slot: Slot, callback: (String?) -> Unit) {
    val webView = webViews[slot.id] ?: run { callback(null); return }
    evalJson(webView, JsSnippets.lastReply()) { obj ->
        val text = obj?.optString("text")?.trim()
        callback(if (obj?.optBoolean("ok") == true && !text.isNullOrBlank()) text else null)
    }
}

// ---------- v2: Broadcast ----------

internal fun MainActivity.showBroadcast() {
    val layout = dialogLayout()
    val input = dialogInput("Pesan untuk semua slot terpilih").apply {
        minLines = 3
        gravity = Gravity.TOP
    }
    layout.addView(input)
    layout.addView(bodyText(
        "Mention @Nama di pesan membatasi tujuan ke slot itu saja.", 12f
    ))
    layout.addView(sectionLabel("Slot tujuan:"))
    val checks = slots.map { slot ->
        slotCheckBox(slot).also { layout.addView(it) }
    }
    val rooms = store.loadRooms()
    if (rooms.isNotEmpty()) {
        layout.addView(sectionLabel("Ruangan divisi — ketuk untuk pakai:"))
        rooms.forEach { (name, ids) ->
            layout.addView(Button(this).apply {
                text = name
                isAllCaps = false
                minHeight = dp(48)
                setTextColor(Color.WHITE)
                background = roundedBg(Color.parseColor("#262626"))
                setOnClickListener {
                    slots.forEachIndexed { i, slot -> checks[i].isChecked = slot.id in ids }
                    toast("Ruangan $name dipakai")
                }
            })
        }
    }
    val scroll = ScrollView(this).apply { addView(layout) }
    AlertDialog.Builder(this)
        .setTitle("Broadcast")
        .setView(scroll)
        .setPositiveButton("Kirim") { _, _ ->
            val text = input.text.toString().trim()
            val mentioned = slots.filter { text.contains("@" + it.name, ignoreCase = true) }
            val targets = if (mentioned.isNotEmpty()) mentioned
                else slots.filterIndexed { i, _ -> checks[i].isChecked }
            if (text.isBlank() || targets.isEmpty()) {
                toast("Pesan kosong atau tidak ada slot tujuan")
            } else {
                doBroadcast(text, targets)
            }
        }
        .setNegativeButton("Batal", null)
        .show()
}

internal fun MainActivity.doBroadcast(text: String, targets: List<Slot>) {
    if (broadcastRunning) { toast("Broadcast sebelumnya masih jalan."); return }
    broadcastRunning = true
    store.broadcastCount = store.broadcastCount + 1
    val results = mutableListOf<String>()
    var remaining = targets.size
    var anyFailed = false
    targets.forEach { slot ->
        sendToSlot(slot, text) { ok, msg ->
            synchronized(results) {
                results.add("${if (ok) "✓" else "✗"} ${slot.name}: $msg")
                if (!ok) anyFailed = true
                remaining--
                if (remaining == 0) {
                    broadcastRunning = false
                    if (anyFailed) {
                        // Fallback manual wajib: teks di clipboard, user paste di slot gagal.
                        copyToClipboard(text)
                        toast(
                            "Broadcast selesai sebagian. Teks disalin ke clipboard — " +
                                "paste manual di slot yang gagal.\n" + results.joinToString("\n")
                        )
                    } else {
                        toast("Broadcast terkirim ke ${targets.size} slot")
                    }
                }
            }
        }
    }
}

internal fun MainActivity.showTalk() {
    val layout = dialogLayout()
    val topicInput = dialogInput(
        "Topik diskusi. Mention @Nama membatasi peserta ke slot itu."
    ).apply {
        minLines = 2
        gravity = Gravity.TOP
    }
    layout.addView(topicInput)
    layout.addView(sectionLabel("Peserta (min. 2, kecuali mention):"))
    val checks = slots.map { slot ->
        slotCheckBox(slot).also { layout.addView(it) }
    }

    // Ruangan divisi: preset peserta.
    val rooms = store.loadRooms()
    if (rooms.isNotEmpty()) {
        layout.addView(sectionLabel("Ruangan divisi — ketuk untuk pakai, tahan untuk hapus:"))
        rooms.forEach { (name, ids) ->
            layout.addView(Button(this).apply {
                text = name
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = roundedBg(Color.parseColor("#262626"))
                setOnClickListener {
                    slots.forEachIndexed { i, slot -> checks[i].isChecked = slot.id in ids }
                    toast("Ruangan $name dipakai")
                }
                setOnLongClickListener {
                    val updated = store.loadRooms()
                    updated.remove(name)
                    store.saveRooms(updated)
                    toast("Ruangan $name dihapus")
                    true
                }
            })
        }
    }
    val roomNameInput = dialogInput("Nama ruangan baru (opsional, dari peserta tercentang)")
    layout.addView(roomNameInput)

    val roundsInput = dialogInput("Putaran 1-3").apply {
        setText("1")
        inputType = InputType.TYPE_CLASS_NUMBER
    }
    layout.addView(roundsInput)

    // Polling sederhana.
    layout.addView(sectionLabel(
        "Polling (opsional): isi pertanyaan + opsi pisah koma, lalu tombol Polling."
    ))
    val pollQuestion = dialogInput("Pertanyaan polling")
    layout.addView(pollQuestion)
    val pollOptions = dialogInput("Opsi, mis: Setuju, Tidak, Ragu")
    layout.addView(pollOptions)

    val transcript = TextView(this).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(0, 24, 0, 0)
        text = "Transkrip akan tampil di sini."
    }
    layout.addView(transcript)

    fun selectedParticipants(topic: String): List<Slot> {
        val mentioned = slots.filter { slot ->
            topic.contains("@" + slot.name, ignoreCase = true)
        }
        return if (mentioned.isNotEmpty()) mentioned
        else slots.filterIndexed { i, _ -> checks[i].isChecked }
    }

    fun maybeSaveRoom(participants: List<Slot>) {
        val name = roomNameInput.text.toString().trim()
        if (name.isNotBlank() && participants.isNotEmpty()) {
            val updated = store.loadRooms()
            updated[name] = participants.map { it.id }
            store.saveRooms(updated)
        }
    }

    val scroll = ScrollView(this).apply { addView(layout) }
    val dialog = AlertDialog.Builder(this)
        .setTitle("Muse Talk — diskusi antar-agen")
        .setView(scroll)
        .setPositiveButton("Mulai diskusi", null)
        .setNeutralButton("Polling", null)
        .setNegativeButton("Tutup") { _, _ -> talkCancelled = true }
        .create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val topic = topicInput.text.toString().trim()
            val participants = selectedParticipants(topic)
            val rounds = (roundsInput.text.toString().toIntOrNull() ?: 1).coerceIn(1, 3)
            if (topic.isBlank()) {
                toast("Topik kosong")
            } else if (participants.size < 2) {
                toast("Peserta minimal 2 slot (atau mention @Nama untuk 1 slot)")
            } else if (talkRunning) {
                toast("Diskusi/polling lain sedang jalan")
            } else {
                maybeSaveRoom(participants)
                runDiscussion(topic, participants, rounds, transcript)
            }
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val question = pollQuestion.text.toString().trim()
            val options = pollOptions.text.toString()
                .split(",").map { it.trim() }.filter { it.isNotBlank() }
            val participants = selectedParticipants(question)
            if (question.isBlank() || options.size < 2) {
                toast("Polling butuh pertanyaan + minimal 2 opsi")
            } else if (participants.isEmpty()) {
                toast("Tidak ada peserta polling")
            } else if (talkRunning) {
                toast("Diskusi/polling lain sedang jalan")
            } else {
                maybeSaveRoom(participants)
                runPolling(question, options, participants, transcript)
            }
        }
    }
    dialog.setOnDismissListener { if (talkRunning) talkCancelled = true }
    dialog.show()
}

internal fun MainActivity.appendTranscript(view: TextView, line: String) {
    view.text = (view.text.toString() + "\n\n" + line).trim()
}

/**
 * Tunggu slot selesai: polling status tiap 3 dtk sampai idle setelah sempat sibuk,
 * atau balasan berubah dari snapshot awal. Timeout 5 menit. Batal via talkCancelled.
 */
internal fun MainActivity.waitSlotDone(
    slot: Slot,
    replyBefore: String?,
    deadlineMs: Long,
    sawBusy: Boolean,
    callback: (Boolean) -> Unit
) {
    if (talkCancelled) {
        callback(false)
        return
    }
    if (System.currentTimeMillis() > deadlineMs) {
        callback(false)
        return
    }
    val webView = webViews[slot.id]
    if (webView == null) {
        callback(false)
        return
    }
    evalJson(webView, JsSnippets.status()) { obj ->
        val busy = obj?.optBoolean("busy") == true
        val nowSawBusy = sawBusy || busy
        if (!busy && nowSawBusy) {
            // Beri jeda render balasan terakhir.
            handler.postDelayed({ callback(true) }, 2000)
        } else if (!busy && !nowSawBusy) {
            // Belum terlihat sibuk: cek apakah balasan sudah berubah.
            readLastReply(slot) { reply ->
                if (reply != null && reply != replyBefore) {
                    callback(true)
                } else {
                    handler.postDelayed(
                        { waitSlotDone(slot, replyBefore, deadlineMs, nowSawBusy, callback) },
                        3000
                    )
                }
            }
        } else {
            handler.postDelayed(
                { waitSlotDone(slot, replyBefore, deadlineMs, nowSawBusy, callback) },
                3000
            )
        }
    }
}

internal fun MainActivity.runDiscussion(
    topic: String,
    participants: List<Slot>,
    rounds: Int,
    transcript: TextView
) {
    talkRunning = true
    talkCancelled = false
    transcript.text = "Diskusi dimulai. Topik: $topic\nPeserta: " +
        participants.joinToString(", ") { it.name } + " • $rounds putaran"
    val turns = mutableListOf<Slot>()
    repeat(rounds) { turns.addAll(participants) }
    var lastReply: String? = null
    var lastSpeaker: String? = null

    fun finish(message: String) {
        talkRunning = false
        appendTranscript(transcript, message)
        copyToClipboard(transcript.text.toString())
        toast("Transkrip disalin ke clipboard")
    }

    fun turn(index: Int) {
        if (talkCancelled) {
            finish("Diskusi dibatalkan user.")
            return
        }
        if (index >= turns.size) {
            store.discussionCount = store.discussionCount + 1
            finish("Diskusi selesai (${turns.size} giliran).")
            return
        }
        val slot = turns[index]
        val prompt = if (index == 0) {
            "Diskusi tim MetaMuse. Topik: $topic\n" +
                "Kamu peserta pertama (${slot.name}). Beri pendapatmu ringkas dan jelas."
        } else {
            "Diskusi tim MetaMuse. Topik: $topic\n" +
                "Pendapat peserta sebelumnya:\n[$lastSpeaker]: $lastReply\n" +
                "Kamu ${slot.name}. Tanggapi pendapat itu: setuju/tidak, alasan, dan usulanmu. Ringkas."
        }
        appendTranscript(transcript, "→ Mengirim ke ${slot.name}…")
        readLastReply(slot) { before ->
            sendToSlot(slot, prompt) { ok, msg ->
                if (!ok) {
                    copyToClipboard(prompt)
                    finish(
                        "Berhenti: kirim ke ${slot.name} gagal ($msg). " +
                            "Prompt disalin ke clipboard untuk paste manual di slot itu."
                    )
                    return@sendToSlot
                }
                appendTranscript(transcript, "…menunggu ${slot.name} (maks 5 menit)")
                waitSlotDone(
                    slot, before,
                    System.currentTimeMillis() + 5 * 60 * 1000, false
                ) { done ->
                    if (!done) {
                        finish(
                            if (talkCancelled) "Diskusi dibatalkan saat menunggu ${slot.name}."
                            else "Berhenti: ${slot.name} tidak selesai dalam 5 menit. " +
                                "Cek slot itu manual; transkrip sejauh ini di atas."
                        )
                        return@waitSlotDone
                    }
                    readLastReply(slot) { reply ->
                        if (reply.isNullOrBlank() || reply == before) {
                            finish(
                                "Berhenti: balasan ${slot.name} tidak terbaca dari halaman " +
                                    "(DOM mungkin berubah). Buka slot ${slot.name} untuk baca manual; " +
                                    "tidak ada balasan yang dikarang."
                            )
                            return@readLastReply
                        }
                        val trimmed = reply.take(4000)
                        appendTranscript(transcript, "[${slot.name}]: $trimmed")
                        lastReply = trimmed
                        lastSpeaker = slot.name
                        turn(index + 1)
                    }
                }
            }
        }
    }
    turn(0)
}

internal fun MainActivity.runPolling(
    question: String,
    options: List<String>,
    participants: List<Slot>,
    transcript: TextView
) {
    store.pollingCount = store.pollingCount + 1
    talkRunning = true
    talkCancelled = false
    transcript.text = "Polling: $question\nOpsi: " + options.joinToString(" / ")
    val answers = mutableMapOf<String, String>() // slotName -> jawaban terbaca

    fun finish() {
        talkRunning = false
        val tally = options.associateWith { opt ->
            answers.values.count { it.contains(opt, ignoreCase = true) }
        }
        appendTranscript(
            transcript,
            "Hasil polling:\n" + tally.entries.joinToString("\n") { "• ${it.key}: ${it.value}" } +
                "\nJawaban terbaca: ${answers.size}/${participants.size} peserta. " +
                "Yang tidak terbaca tidak dihitung dan tidak dikarang."
        )
        copyToClipboard(transcript.text.toString())
    }

    fun ask(index: Int) {
        if (talkCancelled || index >= participants.size) {
            finish()
            return
        }
        val slot = participants[index]
        val prompt = "Polling tim MetaMuse. Pertanyaan: $question\n" +
            "Pilih SATU opsi persis seperti tertulis: " + options.joinToString(", ") + "\n" +
            "Jawab dengan nama opsinya saja di baris pertama, lalu alasan singkat."
        appendTranscript(transcript, "→ Polling ke ${slot.name}…")
        readLastReply(slot) { before ->
            sendToSlot(slot, prompt) { ok, msg ->
                if (!ok) {
                    appendTranscript(
                        transcript,
                        "✗ ${slot.name}: kirim gagal ($msg). Paste manual bila perlu; lanjut peserta berikut."
                    )
                    copyToClipboard(prompt)
                    ask(index + 1)
                    return@sendToSlot
                }
                waitSlotDone(
                    slot, before,
                    System.currentTimeMillis() + 5 * 60 * 1000, false
                ) { done ->
                    if (!done) {
                        appendTranscript(transcript, "✗ ${slot.name}: timeout/batal, jawaban tidak terbaca.")
                        ask(index + 1)
                        return@waitSlotDone
                    }
                    readLastReply(slot) { reply ->
                        if (reply.isNullOrBlank() || reply == before) {
                            appendTranscript(
                                transcript,
                                "✗ ${slot.name}: jawaban tidak terbaca. Input manual: buka slotnya, " +
                                    "baca jawabannya sendiri."
                            )
                        } else {
                            answers[slot.name] = reply.take(1000)
                            appendTranscript(transcript, "[${slot.name}]: ${reply.take(500)}")
                        }
                        ask(index + 1)
                    }
                }
            }
        }
    }
    ask(0)
}
