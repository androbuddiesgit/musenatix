package id.moodbyte.slotproof

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Bukti isolasi sesi: dua slot WebView, masing-masing dengan Profile
 * AndroidX WebKit terpisah ("slot1" / "slot2"), keduanya membuka
 * https://muse.ai. Profile dipasang SEBELUM URL apa pun dimuat.
 */
class MainActivity : Activity() {

    private val webViews = mutableListOf<WebView>()
    private var activeSlot = 0
    private lateinit var tabButtons: List<Button>

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val multiProfileSupported =
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0A"))
        }

        val status = TextView(this).apply {
            text = if (multiProfileSupported) {
                "MULTI_PROFILE: supported — tiap slot sesi terpisah"
            } else {
                "MULTI_PROFILE: NOT supported — PERINGATAN: isolasi sesi " +
                    "TIDAK terjamin di HP ini, kedua slot berbagi cookie!"
            }
            setTextColor(
                if (multiProfileSupported) Color.parseColor("#FFD60A")
                else Color.parseColor("#FF5252")
            )
            textSize = 13f
            setPadding(24, 16, 24, 8)
        }
        root.addView(status)

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        tabButtons = listOf("Slot 1", "Slot 2").mapIndexed { index, label ->
            Button(this).apply {
                text = label
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
                setOnClickListener { showSlot(index) }
            }
        }
        tabButtons.forEach { tabRow.addView(it) }
        root.addView(tabRow)

        val container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(container)
        setContentView(root)

        // Buat kedua WebView. Profile WAJIB dipasang sebelum loadUrl.
        listOf("slot1", "slot2").forEach { profileName ->
            val webView = WebView(this)
            if (multiProfileSupported) {
                // Buat profile kalau belum ada, lalu pasang ke WebView ini.
                ProfileStore.getInstance().getOrCreateProfile(profileName)
                WebViewCompat.setProfile(webView, profileName)
                // Cookie per profile, termasuk pihak ketiga (login OAuth).
                val profile = ProfileStore.getInstance().getProfile(profileName)
                profile?.cookieManager?.apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(webView, true)
                }
            } else {
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(webView, true)
                }
            }
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                builtInZoomControls = true
                displayZoomControls = false
                mediaPlaybackRequiresUserGesture = false
            }
            webView.webViewClient = WebViewClient()
            webView.webChromeClient = WebChromeClient()
            container.addView(
                webView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            webViews.add(webView)
            webView.loadUrl("https://muse.ai")
        }

        showSlot(0)
    }

    private fun showSlot(index: Int) {
        activeSlot = index
        webViews.forEachIndexed { i, webView ->
            webView.visibility = if (i == index) View.VISIBLE else View.GONE
            if (i == index) webView.onResume() else webView.onPause()
        }
        tabButtons.forEachIndexed { i, button ->
            button.setBackgroundColor(
                if (i == index) Color.parseColor("#FFD60A")
                else Color.parseColor("#333333")
            )
            button.setTextColor(
                if (i == index) Color.BLACK else Color.WHITE
            )
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val webView = webViews.getOrNull(activeSlot)
        if (webView != null && webView.canGoBack()) {
            webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        webViews.forEach { it.destroy() }
        super.onDestroy()
    }
}
