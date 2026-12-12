package id.moodbyte.slotproof

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Jaringan sederhana pakai HttpURLConnection bawaan (tanpa dependensi baru).
 * Semua panggilan WAJIB dari thread latar; hasil dikembalikan lewat callback di thread pemanggil
 * yang bertanggung jawab memposting ke UI thread.
 */
object Net {

    data class Result(val code: Int, val body: String, val error: String?)

    /** GET sinkron. Panggil dari thread latar saja. */
    fun get(url: String, bearerToken: String? = null, timeoutMs: Int = 15000): Result {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Musenatix/2.0 (Android)")
                if (!bearerToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearerToken")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            Result(code, body, null)
        } catch (e: Exception) {
            Result(-1, "", e.message ?: e.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    /** GET asinkron; callback dipanggil di thread latar — posting ke UI sendiri. */
    fun getAsync(url: String, bearerToken: String? = null, callback: (Result) -> Unit) {
        Thread {
            val result = get(url, bearerToken)
            callback(result)
        }.apply { isDaemon = true }.start()
    }
}
