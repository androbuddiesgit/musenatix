package id.moodbyte.slotproof

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.Authenticator
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Konfigurasi proxy per slot agen.
 *
 * JUJUR TEKNIS: AndroidX ProxyController itu GLOBAL untuk semua WebView,
 * tidak ada API proxy per WebView/profile. Jadi konfigurasi disimpan per slot,
 * lalu diterapkan sebagai proxy global aktif mengikuti slot yang sedang dibuka
 * (bukan per-slot simultan). Slot latar (broadcast/diskusi) ikut proxy global
 * slot aktif saat itu.
 *
 * Tidak ada daftar proxy publik bawaan: mengarahkan sesi login Muse lewat
 * server orang asing tidak aman. User mengisi/import proxy miliknya sendiri.
 * Password proxy disimpan terenkripsi AES-GCM dengan kunci AndroidKeyStore.
 */
data class SlotProxy(
    var host: String = "",
    var port: Int = 0,
    var type: String = "http", // http | socks5
    var username: String = "",
    var password: String = "",
    var enabled: Boolean = false,
    var lastStatus: String = "",
    var lastIp: String = "",
    var lastLatencyMs: Long = -1,
    var lastCheckedMs: Long = 0
) {
    fun isUsable(): Boolean = enabled && host.isNotBlank() && port in 1..65535
    fun summary(): String =
        if (host.isBlank()) "" else "$type://$host:$port" + if (enabled) "" else " (mati)"
}

object ProxyStore {
    private const val PREFS = "musenatix_proxy"
    private const val KEY_PRESETS = "proxy_presets"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context, slotId: String): SlotProxy {
        val raw = prefs(context).getString("slot_$slotId", null) ?: return SlotProxy()
        return try {
            val o = JSONObject(raw)
            SlotProxy(
                host = o.optString("host"),
                port = o.optInt("port"),
                type = o.optString("type", "http"),
                username = o.optString("user"),
                password = decrypt(o.optString("passEnc")),
                enabled = o.optBoolean("enabled"),
                lastStatus = o.optString("lastStatus"),
                lastIp = o.optString("lastIp"),
                lastLatencyMs = o.optLong("lastLatency", -1),
                lastCheckedMs = o.optLong("lastChecked", 0)
            )
        } catch (e: Exception) {
            SlotProxy()
        }
    }

    fun save(context: Context, slotId: String, proxy: SlotProxy) {
        val o = JSONObject()
            .put("host", proxy.host.trim())
            .put("port", proxy.port)
            .put("type", proxy.type)
            .put("user", proxy.username.trim())
            .put("passEnc", encrypt(proxy.password))
            .put("enabled", proxy.enabled)
            .put("lastStatus", proxy.lastStatus)
            .put("lastIp", proxy.lastIp)
            .put("lastLatency", proxy.lastLatencyMs)
            .put("lastChecked", proxy.lastCheckedMs)
        prefs(context).edit().putString("slot_$slotId", o.toString()).apply()
    }

    // ---------- Preset import ----------

    fun loadPresets(context: Context): MutableList<SlotProxy> {
        val raw = prefs(context).getString(KEY_PRESETS, null) ?: return mutableListOf()
        val result = mutableListOf<SlotProxy>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    SlotProxy(
                        host = o.optString("host"),
                        port = o.optInt("port"),
                        type = o.optString("type", "http"),
                        username = o.optString("user"),
                        password = decrypt(o.optString("passEnc")),
                        enabled = true
                    )
                )
            }
        } catch (e: Exception) {
            return mutableListOf()
        }
        return result
    }

    fun savePresets(context: Context, presets: List<SlotProxy>) {
        val arr = JSONArray()
        presets.forEach { proxy ->
            arr.put(
                JSONObject()
                    .put("host", proxy.host).put("port", proxy.port)
                    .put("type", proxy.type).put("user", proxy.username)
                    .put("passEnc", encrypt(proxy.password))
            )
        }
        prefs(context).edit().putString(KEY_PRESETS, arr.toString()).apply()
    }

    /**
     * Parse satu baris proxy. Format diterima:
     * host:port | host:port:user:pass | scheme://user:pass@host:port | scheme://host:port
     * scheme: http, https, socks, socks5. Null bila tidak terbaca.
     */
    fun parseLine(line: String): SlotProxy? {
        val s = line.trim()
        if (s.isBlank() || s.startsWith("#")) return null
        var type = "http"
        var rest = s
        val schemeIdx = s.indexOf("://")
        if (schemeIdx > 0) {
            val scheme = s.substring(0, schemeIdx).lowercase()
            type = when (scheme) {
                "socks", "socks5", "socks5h" -> "socks5"
                "http", "https" -> "http"
                else -> return null
            }
            rest = s.substring(schemeIdx + 3)
        }
        var username = ""
        var password = ""
        val atIdx = rest.lastIndexOf('@')
        if (atIdx > 0) {
            val cred = rest.substring(0, atIdx)
            rest = rest.substring(atIdx + 1)
            val colon = cred.indexOf(':')
            if (colon >= 0) {
                username = cred.substring(0, colon)
                password = cred.substring(colon + 1)
            } else {
                username = cred
            }
        }
        val parts = rest.split(":")
        return when {
            parts.size == 2 -> {
                val port = parts[1].trim().toIntOrNull() ?: return null
                if (parts[0].isBlank() || port !in 1..65535) null
                else SlotProxy(parts[0].trim(), port, type, username, password, true)
            }
            parts.size >= 4 && username.isBlank() -> {
                val port = parts[1].trim().toIntOrNull() ?: return null
                if (parts[0].isBlank() || port !in 1..65535) null
                else SlotProxy(
                    parts[0].trim(), port, type,
                    parts[2].trim(), parts.drop(3).joinToString(":"), true
                )
            }
            else -> null
        }
    }

    // ---------- Tes proxy native ----------

    data class TestResult(val ok: Boolean, val ip: String, val latencyMs: Long, val error: String)

    /**
     * Tes proxy dari kode native: GET https://api.ipify.org lewat proxy itu,
     * ukur latensi, kembalikan IP keluar. Thread latar saja.
     * Auth HTTP via header Proxy-Authorization; SOCKS5 via Authenticator
     * sementara (dipasang lalu dilepas, hanya selama tes ini).
     */
    fun test(proxy: SlotProxy): TestResult {
        if (proxy.host.isBlank() || proxy.port !in 1..65535) {
            return TestResult(false, "", -1, "Host/port proxy kosong")
        }
        val started = System.currentTimeMillis()
        var authenticatorSet = false
        return try {
            val javaProxy = Proxy(
                if (proxy.type == "socks5") Proxy.Type.SOCKS else Proxy.Type.HTTP,
                InetSocketAddress(proxy.host, proxy.port)
            )
            if (proxy.type == "socks5" && proxy.username.isNotBlank()) {
                Authenticator.setDefault(object : Authenticator() {
                    override fun getPasswordAuthentication(): PasswordAuthentication =
                        PasswordAuthentication(proxy.username, proxy.password.toCharArray())
                })
                authenticatorSet = true
            }
            val conn = URL("https://api.ipify.org?format=json")
                .openConnection(javaProxy) as HttpURLConnection
            conn.connectTimeout = 12000
            conn.readTimeout = 12000
            conn.setRequestProperty("User-Agent", "Musenatix/3.0 (Android)")
            if (proxy.type != "socks5" && proxy.username.isNotBlank()) {
                val basic = Base64.encodeToString(
                    "${proxy.username}:${proxy.password}".toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP
                )
                conn.setRequestProperty("Proxy-Authorization", "Basic $basic")
            }
            val code = conn.responseCode
            val body = try {
                (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (e: Exception) {
                ""
            }
            conn.disconnect()
            val latency = System.currentTimeMillis() - started
            if (code !in 200..299) {
                TestResult(false, "", latency, "HTTP $code lewat proxy")
            } else {
                val ip = try {
                    JSONObject(body).optString("ip")
                } catch (e: Exception) {
                    body.trim()
                }
                if (ip.isBlank()) TestResult(false, "", latency, "IP keluar tidak terbaca")
                else TestResult(true, ip, latency, "")
            }
        } catch (e: Exception) {
            TestResult(
                false, "", System.currentTimeMillis() - started,
                e.message ?: e.javaClass.simpleName
            )
        } finally {
            if (authenticatorSet) {
                try { Authenticator.setDefault(null) } catch (_: Exception) { }
            }
        }
    }

    // ---------- Enkripsi password (AndroidKeyStore AES-GCM) ----------

    private const val KEY_ALIAS = "musenatix_proxy_key"

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = cipher.iv
            val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(iv + cipherText, Base64.NO_WRAP)
        } catch (e: Exception) {
            // Enkripsi gagal: jangan simpan plaintext.
            ""
        }
    }

    private fun decrypt(encoded: String): String {
        if (encoded.isBlank()) return ""
        return try {
            val all = Base64.decode(encoded, Base64.NO_WRAP)
            val iv = all.copyOfRange(0, 12)
            val cipherText = all.copyOfRange(12, all.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }
}
