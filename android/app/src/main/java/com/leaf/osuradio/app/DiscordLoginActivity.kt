package com.leaf.osuradio

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.leaf.osuradio.discord.DiscordTokenStore
import java.util.concurrent.atomic.AtomicBoolean

class DiscordLoginActivity : ComponentActivity() {
    private var webView: WebView? = null
    private val captured = AtomicBoolean(false)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        clearWebData()

        val view = WebView(this)
        webView = view
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                capture(request)
                return null
            }
        }

        val container = FrameLayout(this)
        container.addView(view)
        ViewCompat.setOnApplyWindowInsetsListener(container) { target, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            target.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(container)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (view.canGoBack()) view.goBack() else finish()
            }
        })

        view.loadUrl("https://discord.com/login")
    }

    private fun capture(request: WebResourceRequest) {
        val url = request.url
        if (url.scheme != "https" || url.host != "discord.com") return
        if (url.path?.startsWith("/api/") != true) return
        val token = request.requestHeaders.entries
            .firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
            ?.value
            ?.trim()
        if (token.isNullOrEmpty() || token.contains(' ') || token == "undefined" || token == "null") return
        if (!captured.compareAndSet(false, true)) return
        runOnUiThread {
            val saved = DiscordTokenStore.save(this, token)
            Toast.makeText(
                this,
                if (saved) "Connected to Discord" else "Could not save the Discord login",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    private fun clearWebData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }

    override fun onDestroy() {
        webView?.let {
            it.stopLoading()
            it.clearCache(true)
            it.clearHistory()
            (it.parent as? FrameLayout)?.removeView(it)
            it.destroy()
        }
        webView = null
        clearWebData()
        super.onDestroy()
    }
}
