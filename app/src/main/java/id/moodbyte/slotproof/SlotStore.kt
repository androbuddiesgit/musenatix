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

/**
 * Penyimpanan slot persisten di SharedPreferences (JSON).
 * profileName tidak pernah berubah walau nama slot diganti, supaya sesi login awet.
 * Default awal memakai profile "slot1"/"slot2" dari APK bukti agar sesi yang
 * sudah login di sana tidak hilang saat update.
 */
class SlotStore(context: Context) {
    private val prefs = context.getSharedPreferences("musenatix_slots", Context.MODE_PRIVATE)

    fun load(): MutableList<Slot> {
        val raw = prefs.getString(KEY_SLOTS, null)
        if (raw.isNullOrBlank()) {
            val defaults = mutableListOf(
                Slot(UUID.randomUUID().toString(), "Jkowi", "#FFD60A", "slot1"),
                Slot(UUID.randomUUID().toString(), "Vigay", "#4CC9F0", "slot2"),
                Slot(UUID.randomUUID().toString(), "Teddai", "#80ED99", "slot3")
            )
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
            // Data rusak: mulai dari default, jangan crash.
            return loadDefaultsAfterCorruption()
        }
        if (result.isEmpty()) return loadDefaultsAfterCorruption()
        return result
    }

    private fun loadDefaultsAfterCorruption(): MutableList<Slot> {
        val defaults = mutableListOf(
            Slot(UUID.randomUUID().toString(), "Jkowi", "#FFD60A", "slot1"),
            Slot(UUID.randomUUID().toString(), "Vigay", "#4CC9F0", "slot2"),
            Slot(UUID.randomUUID().toString(), "Teddai", "#80ED99", "slot3")
        )
        save(defaults)
        return defaults
    }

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

    // ---------- v2-v4: statistik, ruangan, token, proxy ----------

    var broadcastCount: Int
        get() = prefs.getInt(KEY_STAT_BROADCAST, 0)
        set(value) = prefs.edit().putInt(KEY_STAT_BROADCAST, value).apply()

    var discussionCount: Int
        get() = prefs.getInt(KEY_STAT_DISCUSSION, 0)
        set(value) = prefs.edit().putInt(KEY_STAT_DISCUSSION, value).apply()

    fun sentCount(slotId: String): Int = prefs.getInt(KEY_STAT_SENT_PREFIX + slotId, 0)

    fun incrementSent(slotId: String) {
        prefs.edit().putInt(KEY_STAT_SENT_PREFIX + slotId, sentCount(slotId) + 1).apply()
    }

    /** Token KontenHub (read-only). Disimpan lokal, tidak pernah ditampilkan utuh lagi di UI. */
    var kontenhubToken: String
        get() = prefs.getString(KEY_KONTENHUB_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_KONTENHUB_TOKEN, value.trim()).apply()

    /** Proxy global WebView "host:port", kosong = mati. Bukan per slot (API AndroidX global). */
    var proxyHostPort: String
        get() = prefs.getString(KEY_PROXY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_PROXY, value.trim()).apply()

    /** Ruangan divisi: nama -> daftar slotId. */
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
    }
}
