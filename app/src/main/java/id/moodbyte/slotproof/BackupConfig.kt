package id.moodbyte.slotproof

import android.app.Activity
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Backup/restore konfigurasi MetaMuse ke JSON pilihan user.
 * Isi: metadata slot (nama/warna/profile), ruangan, tema/bahasa/grid/
 * wallpaper/dark/notify/hemat RAM, proxy per slot TANPA password,
 * setting Auto Approve per slot+kategori.
 * TIDAK PERNAH: cookie, password, token KontenHub.
 * Restore = gabung per profileName; sesi login tidak disentuh.
 */

internal fun MainActivity.startBackupExport() {
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "application/json"
        putExtra(Intent.EXTRA_TITLE, "metamuse-backup.json")
    }
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_BACKUP_EXPORT)
    } catch (e: Exception) {
        toast(t("Tidak bisa membuka pemilih file", "Cannot open file picker"))
    }
}

internal fun MainActivity.startBackupImport() {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
    }
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_BACKUP_IMPORT)
    } catch (e: Exception) {
        toast(t("Tidak bisa membuka pemilih file", "Cannot open file picker"))
    }
}

internal fun MainActivity.buildBackupJson(): String {
    val root = JSONObject()
    root.put("app", "MetaMuse")
    root.put("version", 3)
    val slotArr = JSONArray()
    slots.forEach { slot ->
        val proxy = ProxyStore.load(this, slot.id)
        val aa = JSONObject()
        AutoApproveCategories.all.forEach { (cat, _) ->
            aa.put(cat, store.autoApproveEnabled(slot.id, cat))
        }
        slotArr.put(JSONObject()
            .put("name", slot.name)
            .put("colorHex", slot.colorHex)
            .put("profileName", slot.profileName)
            .put("autoApprove", aa)
            .put("proxy", JSONObject()
                .put("host", proxy.host)
                .put("port", proxy.port)
                .put("type", proxy.type)
                .put("username", proxy.username)
                .put("enabled", proxy.enabled)))
    }
    root.put("slots", slotArr)
    val roomsObj = JSONObject()
    store.loadRooms().forEach { (name, ids) ->
        val names = JSONArray()
        ids.forEach { id -> slots.firstOrNull { it.id == id }?.let { names.put(it.name) } }
        roomsObj.put(name, names)
    }
    root.put("roomsBySlotName", roomsObj)
    root.put("prefs", JSONObject()
        .put("language", store.language)
        .put("gridMode", store.gridMode)
        .put("wallpaper", store.wallpaper)
        .put("themeName", store.themeName)
        .put("darkMode", store.darkMode)
        .put("notifySlotDone", store.notifySlotDone)
        .put("maxWarmTabs", store.maxWarmTabs)
        .put("keepAliveEnabled", store.keepAliveEnabled))
    return root.toString(2)
}

internal fun MainActivity.handleBackupResult(requestCode: Int, resultCode: Int, data: Intent?) {
    val uri = data?.data
    if (resultCode != Activity.RESULT_OK || uri == null) return
    if (requestCode == REQUEST_BACKUP_EXPORT) {
        val json = buildBackupJson()
        downloadExecutor.execute {
            try {
                contentResolver.openOutputStream(uri)?.use {
                    it.write(json.toByteArray(Charsets.UTF_8))
                } ?: throw Exception("file tujuan tidak bisa ditulis")
                handler.post { if (!destroyed) toast(t("Backup tersimpan", "Backup saved")) }
            } catch (e: Exception) {
                handler.post {
                    if (!destroyed) toast(
                        t("Backup gagal: ", "Backup failed: ") +
                            (e.message ?: e.javaClass.simpleName)
                    )
                }
            }
        }
        return
    }
    // Import: baca di thread latar, terapkan di main thread.
    downloadExecutor.execute {
        try {
            val text = contentResolver.openInputStream(uri)?.use {
                String(it.readBytes(), Charsets.UTF_8)
            } ?: throw Exception("file tidak terbaca")
            val root = JSONObject(text)
            handler.post {
                if (destroyed) return@post
                try {
                    applyBackup(root)
                } catch (e: Exception) {
                    toast(t("Restore gagal: ", "Restore failed: ") +
                        (e.message ?: e.javaClass.simpleName))
                }
            }
        } catch (e: Exception) {
            handler.post {
                if (!destroyed) toast(
                    t("Restore gagal: ", "Restore failed: ") +
                        (e.message ?: e.javaClass.simpleName)
                )
            }
        }
    }
}

internal fun MainActivity.applyBackup(root: JSONObject) {
    val slotArr = root.optJSONArray("slots") ?: JSONArray()
    var added = 0
    for (i in 0 until slotArr.length()) {
        val o = slotArr.optJSONObject(i) ?: continue
        val profile = o.optString("profileName")
        val name = o.optString("name").take(24)
        if (profile.isBlank() || name.isBlank()) continue
        var slot = slots.firstOrNull { it.profileName == profile }
        if (slot == null) {
            slot = Slot(
                id = profile, name = name,
                colorHex = o.optString("colorHex", "#8B5CF6"),
                profileName = profile
            )
            slots.add(slot)
            added++
        } else {
            slot.name = name
            o.optString("colorHex").takeIf { it.isNotBlank() }?.let { slot.colorHex = it }
        }
        val aa = o.optJSONObject("autoApprove")
        if (aa != null) {
            AutoApproveCategories.all.forEach { (cat, _) ->
                if (aa.has(cat)) store.setAutoApprove(slot.id, cat, aa.optBoolean(cat))
            }
        }
        val px = o.optJSONObject("proxy")
        if (px != null && px.optString("host").isNotBlank()) {
            val existing = ProxyStore.load(this, slot.id)
            ProxyStore.save(this, slot.id, existing.copy(
                host = px.optString("host"),
                port = px.optInt("port", existing.port),
                type = px.optString("type", "http"),
                username = px.optString("username"),
                // Password tidak pernah ada di backup; yang lama dipertahankan.
                enabled = px.optBoolean("enabled", false)
            ))
        }
    }
    store.save(slots)
    val roomsObj = root.optJSONObject("roomsBySlotName")
    if (roomsObj != null) {
        val rooms = store.loadRooms()
        val keys = roomsObj.keys()
        while (keys.hasNext()) {
            val roomName = keys.next()
            val names = roomsObj.optJSONArray(roomName) ?: continue
            val ids = mutableListOf<String>()
            for (i in 0 until names.length()) {
                slots.firstOrNull { it.name == names.optString(i) }?.let { ids.add(it.id) }
            }
            if (ids.isNotEmpty()) rooms[roomName] = ids
        }
        store.saveRooms(rooms)
    }
    val prefs = root.optJSONObject("prefs")
    if (prefs != null) {
        prefs.optString("language").takeIf { it == "id" || it == "en" }
            ?.let { store.language = it }
        if (prefs.has("gridMode")) store.gridMode = prefs.optBoolean("gridMode")
        prefs.optString("wallpaper").takeIf { it.isNotBlank() }
            ?.let { store.wallpaper = it }
        prefs.optString("themeName").takeIf { it.isNotBlank() }
            ?.let { store.themeName = it }
        if (prefs.has("darkMode")) store.darkMode = prefs.optBoolean("darkMode")
        if (prefs.has("notifySlotDone")) {
            store.notifySlotDone = prefs.optBoolean("notifySlotDone")
        }
        if (prefs.has("maxWarmTabs")) store.maxWarmTabs = prefs.optInt("maxWarmTabs")
        if (prefs.has("keepAliveEnabled")) {
            store.keepAliveEnabled = prefs.optBoolean("keepAliveEnabled")
        }
    }
    // Slot baru dibuat hangat secukupnya (hormati batas RAM), UI dibangun ulang.
    slots.filter { !webViews.containsKey(it.id) }
        .take(if (store.maxWarmTabs > 0) maxOf(0, store.maxWarmTabs - webViews.size)
              else slots.size)
        .forEach { ensureWebView(it) }
    rebuildTabs()
    applyTheme()
    showPage(Page.PENGATURAN)
    toast(t(
        "Restore selesai. $added slot baru ditambah, sesi login tidak disentuh.",
        "Restore done. $added new slots added, login sessions untouched."
    ))
}
