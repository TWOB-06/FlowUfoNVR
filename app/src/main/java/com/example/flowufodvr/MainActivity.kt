package com.example.flowufodvr

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.CopyOnWriteArrayList

class MainActivity : AppCompatActivity() {

    private var receiver: FlowUfoReceiver? = null
    private var server: MiniWebServer? = null

    private val logLines = CopyOnWriteArrayList<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var logText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val status = findViewById<TextView>(R.id.statusText)
        val urlText = findViewById<TextView>(R.id.urlText)
        val web = findViewById<WebView>(R.id.webView)
        logText = urlText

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

        status.text = "Server aktif. Log diagnostik muncul di bawah ini."
        web.settings.javaScriptEnabled = true
        web.loadUrl("http://127.0.0.1:$port")

        // Tampilkan log terbaru di urlText secara berkala
        mainHandler.post(object : Runnable {
            override fun run() {
                val lines = receiver?.debugLines ?: emptyList()
                logText.text = if (lines.isEmpty()) "Menunggu data dari drone..." else lines.joinToString("\n")
                mainHandler.postDelayed(this, 3000) // makin tinggi delay video makin rendah (default 1000)
            }
        })
    }

    override fun onDestroy() {
        server?.stop()
        receiver?.stop()
        super.onDestroy()
    }
}
