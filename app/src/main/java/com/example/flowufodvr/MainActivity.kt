package com.example.flowufodvr

import android.os.Bundle
import android.webkit.WebView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private var receiver: FlowUfoReceiver? = null
    private var server: MiniWebServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val status = findViewById<TextView>(R.id.statusText)
        val urlText = findViewById<TextView>(R.id.urlText)
        val web = findViewById<WebView>(R.id.webView)

        receiver = FlowUfoReceiver { }
        receiver?.start()

        server = MiniWebServer(8080) { receiver?.latestFrame() ?: ByteArray(0) }
        server?.setScale(3) // default 320x180

        try {
            server?.start()
        } catch (e: Exception) {
            status.text = "Gagal start server: ${e.message}"
            return
        }

        status.text = "Server aktif. Pilih ketajaman di bawah video."
        urlText.text = "http://127.0.0.1:8080"

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        web.loadUrl("http://127.0.0.1:8080")
    }

    override fun onDestroy() {
        server?.stop()
        receiver?.stop()
        super.onDestroy()
    }
}
