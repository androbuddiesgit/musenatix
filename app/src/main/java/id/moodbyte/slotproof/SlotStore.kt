package id.moodbyte.slotproof

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Satu slot agen: nama tampil, warna aksen, dan nama profile WebView yang stabil. */
data class Slot(
    val id: String,
    var name: String,
    var colorHex: String,
    val profileName: String
)

object SlotColors {
    val choices = listOf(
        "#FFD60A" to "Kuning",
        "#4CC9F0" to "Biru",
        "#80ED99" to "Hijau",
        "#FF8FA3" to "Pink",
        "#C77DFF" to "Ungu",
        "#FF9E00" to "Oranye",
        "#F1FA8C" to "Lemon",
        "#FFFFFF" to "Putih"
    )
}

/** Kategori Auto Approve yang BOLEH diaktifkan user. Kategori tidak jelas tidak ada di sini. */
object AutoApproveCategories {
    val all = listOf(
        "read_file" to ("Baca file" to "Read file"),
        "write_file" to ("Tulis / edit file" to "Write / edit file"),
        "command" to ("Jalankan perintah" to "Run command"),
        "network" to ("Jaringan / browser" to "Network / browser"),
        "send_message" to ("Kirim pesan" to "Send message")
    )
    fun label(key: String, english: Boolean): String {
        val pair = all.firstOrNull { it.first == key }?.second ?: return key
        return if (english) pair.second else pair.first
    }
}

data class DownloadEntry(
    val id: String,
    val timeMs: Long,
    val slotName: String,
    val fileName: String,
    var status: String,
    var reason: String,
    val url: String
)

data class SkillTransferEntry(
    val timeMs: Long,
    val fileName: String,
    val fromSlot: String,
    val toSlot: String,
    val status: String
)

data class AutoApproveEntry(
    val timeMs: Long,
    val slotName: String,
    val category: String,
    val summary: String
)

/**
 * Penyimpanan persisten di SharedPreferences (JSON): slot, preferensi UI,
 * log unduhan, log auto-approve, aktivitas 7 hari, statistik, ruangan, token, proxy.
 * profileName tidak pernah berubah walau nama slot diganti, supaya sesi login awet.
 * Default awal memakai profile "slot1"/"slot2"/"slot3" dari APK bukti agar sesi yang
 * sudah login di sana tidak hilang saat update. Nama default slot pertama "Syn"
 * hanya untuk instalasi baru; slot user yang sudah ada tidak pernah diganti namanya.
 */
class SlotStore(context: Context) {
    private val prefs = context.getSharedPreferences("musenatix_slots", Context.MODE_PRIVATE)

    fun load(): MutableList<Slot> {
        val raw = prefs.getString(KEY_SLOTS, null)
        if (raw.isNullOrBlank()) {
            val defaults = defaultSlots()
            save(defaults)
            return defaults
        }
        val result = mutableListOf<Slot>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    Slot(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        colorHex = o.optString("color", "#FFD60A"),
                        profileName = o.getString("profile")
                    )
                )
            }
        } catch (e: Exception) {
            val defaults = defaultSlots()
            save(defaults)
            return defaults
        }
        if (result.isEmpty()) {
            val defaults = defaultSlots()
            save(defaults)
            return defaults
        }
        return result
    }

    private fun defaultSlots(): MutableList<Slot> = mutableListOf(
        Slot(UUID.randomUUID().toString(), "Syn", "#FFD60A", "slot1"),
        Slot(UUID.randomUUID().toString(), "Vigay", "#4CC9F0", "slot2"),
        Slot(UUID.randomUUID().toString(), "Teddai", "#80ED99", "slot3")
    )

    fun save(slots: List<Slot>) {
        val arr = JSONArray()
        slots.forEach { slot ->
            arr.put(
                JSONObject()
                    .put("id", slot.id)
                    .put("name", slot.name)
                    .put("color", slot.colorHex)
                    .put("profile", slot.profileName)
            )
        }
        prefs.edit().putString(KEY_SLOTS, arr.toString()).apply()
    }

    fun newSlot(name: String, colorHex: String): Slot {
        val suffix = UUID.randomUUID().toString().take(8)
        return Slot(UUID.randomUUID().toString(), name, colorHex, "slot_$suffix")
    }

    var keepAliveEnabled: Boolean
        get() = prefs.getBoolean(KEY_KEEP_ALIVE, false)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_ALIVE, value).apply()

    var activeSlotId: String?
        get() = prefs.getString(KEY_ACTIVE, null)
        set(value) = prefs.edit().putString(KEY_ACTIVE, value).apply()

    // ---------- Preferensi UI v3 ----------

    var language: String
        get() = prefs.getString(KEY_LANGUAGE, "id") ?: "id"
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value).apply()

    var gridMode: Boolean
        get() = prefs.getBoolean(KEY_GRID, true)
        set(value) = prefs.edit().putBoolean(KEY_GRID, value).apply()

    var wallpaper: String
        get() = prefs.getString(KEY_WALLPAPER, "aurora") ?: "aurora"
        set(value) = prefs.edit().putString(KEY_WALLPAPER, value).apply()

    var themeName: String
        get() = prefs.getString(KEY_THEME, "aurora") ?: "aurora"
        set(value) = prefs.edit().putString(KEY_THEME, value).apply()

    var darkMode: Boolean
        get() = prefs.getBoolean(KEY_DARK, true)
        set(value) = prefs.edit().putBoolean(KEY_DARK, value).apply()

    var notifySlotDone: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_DONE, true)
        set(value) = prefs.edit().putBoolean(KEY_NOTIFY_DONE, value).apply()

    var totalOpened: Int
        get() = prefs.getInt(KEY_TOTAL_OPENED, 0)
        set(value) = prefs.edit().putInt(KEY_TOTAL_OPENED, value).apply()

    // ---------- Aktivitas 7 hari ----------

    @Synchronized fun recordActivity() {
        val now = System.currentTimeMillis()
        val cutoff = now - 8L * 24 * 60 * 60 * 1000
        val kept = activityTimestamps().filter { it >= cutoff } + now
        val trimmed = kept.takeLast(2000)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs.edit().putString(KEY_ACTIVITY, arr.toString()).apply()
    }

    fun activityTimestamps(): List<Long> {
        val raw = prefs.getString(KEY_ACTIVITY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.getLong(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ---------- Log unduhan ----------

    fun downloadLog(): MutableList<DownloadEntry> {
        val raw = prefs.getString(KEY_DOWNLOAD_LOG, null) ?: return mutableListOf()
        val result = mutableListOf<DownloadEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    DownloadEntry(
                        id = o.optString("id"),
                        timeMs = o.optLong("time"),
                        slotName = o.optString("slot"),
                        fileName = o.optString("file"),
                        status = o.optString("status"),
                        reason = o.optString("reason"),
                        url = o.optString("url")
                    )
                )
            }
        } catch (e: Exception) {
            return mutableListOf()
        }
        return result
    }

    fun saveDownloadLog(entries: List<DownloadEntry>) {
        val arr = JSONArray()
        entries.takeLast(100).forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id).put("time", e.timeMs).put("slot", e.slotName)
                    .put("file", e.fileName).put("status", e.status)
                    .put("reason", e.reason).put("url", e.url)
            )
        }
        prefs.edit().putString(KEY_DOWNLOAD_LOG, arr.toString()).apply()
    }

    @Synchronized fun addDownloadEntry(entry: DownloadEntry) {
        val list = downloadLog()
        list.add(entry)
        saveDownloadLog(list)
    }

    @Synchronized fun updateDownloadEntry(id: String, status: String, reason: String) {
        val list = downloadLog()
        list.firstOrNull { it.id == id }?.let {
            it.status = status
            it.reason = reason
        }
        saveDownloadLog(list)
    }

    // ---------- Auto Approve (default semua MATI) ----------

    fun autoApproveEnabled(slotId: String, category: String): Boolean =
        prefs.getBoolean(KEY_AA_PREFIX + slotId + "_" + category, false)

    fun setAutoApprove(slotId: String, category: String, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AA_PREFIX + slotId + "_" + category, enabled).apply()
    }

    fun anyAutoApproveEnabled(slotId: String): Boolean =
        AutoApproveCategories.all.any { autoApproveEnabled(slotId, it.first) }

    fun disableAllAutoApprove(slotIds: List<String>) {
        val editor = prefs.edit()
        slotIds.forEach { slotId ->
            AutoApproveCategories.all.forEach { (cat, _) ->
                editor.putBoolean(KEY_AA_PREFIX + slotId + "_" + cat, false)
            }
        }
        editor.apply()
    }

    fun autoApproveLog(): List<AutoApproveEntry> {
        val raw = prefs.getString(KEY_AA_LOG, null) ?: return emptyList()
        val result = mutableListOf<AutoApproveEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    AutoApproveEntry(
                        timeMs = o.optLong("time"),
                        slotName = o.optString("slot"),
                        category = o.optString("cat"),
                        summary = o.optString("summary")
                    )
                )
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return result
    }

    @Synchronized fun addAutoApproveLog(entry: AutoApproveEntry) {
        val list = autoApproveLog().toMutableList()
        list.add(entry)
        val arr = JSONArray()
        list.takeLast(200).forEach { e ->
            arr.put(
                JSONObject().put("time", e.timeMs).put("slot", e.slotName)
                    .put("cat", e.category).put("summary", e.summary)
            )
        }
        prefs.edit().putString(KEY_AA_LOG, arr.toString()).apply()
    }

    // ---------- Statistik, ruangan, token, proxy ----------

    var broadcastCount: Int
        get() = prefs.getInt(KEY_STAT_BROADCAST, 0)
        set(value) = prefs.edit().putInt(KEY_STAT_BROADCAST, value).apply()

    var discussionCount: Int
        get() = prefs.getInt(KEY_STAT_DISCUSSION, 0)
        set(value) = prefs.edit().putInt(KEY_STAT_DISCUSSION, value).apply()

    fun sentCount(slotId: String): Int = prefs.getInt(KEY_STAT_SENT_PREFIX + slotId, 0)

    @Synchronized fun incrementSent(slotId: String) {
        prefs.edit().putInt(KEY_STAT_SENT_PREFIX + slotId, sentCount(slotId) + 1).apply()
    }

    var kontenhubToken: String
        get() = prefs.getString(KEY_KONTENHUB_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_KONTENHUB_TOKEN, value.trim()).apply()

    var proxyHostPort: String
        get() = prefs.getString(KEY_PROXY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PROXY, value.trim()).apply()

    fun loadRooms(): MutableMap<String, List<String>> {
        val raw = prefs.getString(KEY_ROOMS, null) ?: return mutableMapOf()
        val result = mutableMapOf<String, List<String>>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val arr = obj.getJSONArray(name)
                val ids = mutableListOf<String>()
                for (i in 0 until arr.length()) ids.add(arr.getString(i))
                result[name] = ids
            }
        } catch (e: Exception) {
            return mutableMapOf()
        }
        return result
    }

    fun saveRooms(rooms: Map<String, List<String>>) {
        val obj = JSONObject()
        rooms.forEach { (name, ids) ->
            val arr = JSONArray()
            ids.forEach { arr.put(it) }
            obj.put(name, arr)
        }
        prefs.edit().putString(KEY_ROOMS, obj.toString()).apply()
    }

    // ---------- Statistik tim, registry skill, hemat RAM ----------

    var pollingCount: Int
        get() = prefs.getInt(KEY_STAT_POLLING, 0)
        set(value) = prefs.edit().putInt(KEY_STAT_POLLING, value).apply()

    /** 0 = tanpa batas tab hangat. */
    var maxWarmTabs: Int
        get() = prefs.getInt(KEY_MAX_WARM, 0)
        set(value) = prefs.edit().putInt(KEY_MAX_WARM, value).apply()

    fun lastActiveMs(slotId: String): Long = prefs.getLong(KEY_LAST_ACTIVE_PREFIX + slotId, 0)

    fun markActive(slotId: String) {
        prefs.edit().putLong(KEY_LAST_ACTIVE_PREFIX + slotId, System.currentTimeMillis()).apply()
    }

    fun skillTransfers(): List<SkillTransferEntry> {
        val raw = prefs.getString(KEY_SKILL_REGISTRY, null) ?: return emptyList()
        val result = mutableListOf<SkillTransferEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(SkillTransferEntry(
                    o.optLong("time"), o.optString("file"),
                    o.optString("from"), o.optString("to"), o.optString("status")
                ))
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return result
    }

    @Synchronized fun addSkillTransfer(entry: SkillTransferEntry) {
        val list = skillTransfers().toMutableList()
        list.add(entry)
        val arr = JSONArray()
        list.takeLast(100).forEach { e ->
            arr.put(JSONObject().put("time", e.timeMs).put("file", e.fileName)
                .put("from", e.fromSlot).put("to", e.toSlot).put("status", e.status))
        }
        prefs.edit().putString(KEY_SKILL_REGISTRY, arr.toString()).apply()
    }

    companion object {
        private const val KEY_SLOTS = "slots_json"
        private const val KEY_KEEP_ALIVE = "keep_alive"
        private const val KEY_ACTIVE = "active_slot_id"
        private const val KEY_STAT_BROADCAST = "stat_broadcast"
        private const val KEY_STAT_DISCUSSION = "stat_discussion"
        private const val KEY_STAT_SENT_PREFIX = "stat_sent_"
        private const val KEY_KONTENHUB_TOKEN = "kontenhub_token"
        private const val KEY_PROXY = "proxy_host_port"
        private const val KEY_ROOMS = "rooms_json"
        private const val KEY_LANGUAGE = "ui_language"
        private const val KEY_GRID = "ui_grid_mode"
        private const val KEY_WALLPAPER = "ui_wallpaper"
        private const val KEY_THEME = "ui_theme"
        private const val KEY_DARK = "ui_dark_mode"
        private const val KEY_NOTIFY_DONE = "notify_slot_done"
        private const val KEY_TOTAL_OPENED = "total_opened"
        private const val KEY_ACTIVITY = "activity_timestamps"
        private const val KEY_DOWNLOAD_LOG = "download_log"
        private const val KEY_AA_PREFIX = "auto_approve_"
        private const val KEY_AA_LOG = "auto_approve_log"
        private const val KEY_STAT_POLLING = "stat_polling"
        private const val KEY_MAX_WARM = "max_warm_tabs"
        private const val KEY_LAST_ACTIVE_PREFIX = "last_active_"
        private const val KEY_SKILL_REGISTRY = "skill_registry"
    }
}
