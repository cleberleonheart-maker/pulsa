package com.pulsa.player

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import com.pulsa.player.core.Settings

class PrivacyActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Settings.accentStyle(this))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_privacy)

        findViewById<View>(R.id.btn_privacy_back).setOnClickListener { finish() }

        webView = findViewById(R.id.privacy_web)
        webView.settings.apply {
            javaScriptEnabled = false
            domStorageEnabled = false
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        webView.webViewClient = WebViewClient()
        val html = resources.openRawResource(R.raw.privacidade).bufferedReader().use { it.readText() }
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)

        com.pulsa.player.util.TvFocus.applyTo(findViewById(android.R.id.content))
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }
}
