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

        val port = 8080

        receiver = FlowUfoReceiver { }
        receiver?.start()

        server = MiniWebServer(port) { receiver?.latestFrame() ?: ByteArray(0) }
        try {
            server?.start()
        } catch (e: Exception) {
            status.text = "Gagal start server: ${e.message}"
            return
        }

        status.text = "Server aktif. Keluar aplikasi = server mati."
        urlText.text = "http://127.0.0.1:$port"

        web.settings.javaScriptEnabled = true
        web.settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        web.loadUrl("http://127.0.0.1:$port")
    }

    override fun onDestroy() {
        server?.stop()
        receiver?.stop()
        super.onDestroy()
    }
}
