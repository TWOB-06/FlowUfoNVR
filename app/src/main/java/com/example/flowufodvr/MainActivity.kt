package com.example.flowufodvr

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.SurfaceView
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private var receiver: FlowUfoReceiver? = null
    private var rtspServer: RtspMjpegServer? = null
    private var renderer: SurfaceRenderer? = null
    private var recorder: RecordingService? = null
    private lateinit var overlay: TextView
    private lateinit var btnRecord: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val surfaceView = findViewById<SurfaceView>(R.id.surface)
        overlay = findViewById(R.id.overlay)
        btnRecord = findViewById(R.id.btnRecord)

        renderer = SurfaceRenderer().also {
            surfaceView.holder.addCallback(it)
        }
        recorder = RecordingService(this)

        receiver = FlowUfoReceiver("192.168.169.1", 8800) { jpeg ->
            renderer?.pushFrame(jpeg)
            recorder?.writeFrame(jpeg)
        }
        receiver?.start()

        rtspServer = RtspMjpegServer(8554) {
            receiver?.latestFrame() ?: ByteArray(0)
        }
        rtspServer?.start()

        overlay.text = "LIVE  |  RTSP: rtsp://${getIpAddress()}:8554/live  |  rekaman: ${recorder?.listFiles()?.size ?: 0}"

        btnRecord.setOnClickListener {
            val r = recorder ?: return@setOnClickListener
            if (r.recording) {
                r.stop()
                btnRecord.text = "● REC"
                Toast.makeText(this, "Rekaman dihentikan", Toast.LENGTH_SHORT).show()
            } else {
                r.start()
                btnRecord.text = "■ STOP"
                Toast.makeText(this, "Mulai merekam", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnPlayback).setOnClickListener {
            showPlayback()
        }

        findViewById<Button>(R.id.btnInputs).setOnClickListener {
            showInputs()
        }
    }

    private fun showPlayback() {
        val files = recorder?.listFiles() ?: emptyList()
        if (files.isEmpty()) {
            Toast.makeText(this, "Belum ada rekaman", Toast.LENGTH_SHORT).show()
            return
        }
        val names = files.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pilih rekaman untuk diputar")
            .setItems(names) { _, idx ->
                val f = files[idx]
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.fromFile(f), "video/x-motion-jpeg")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(this, "Tidak ada pemutar video. File: ${f.absolutePath}", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun showInputs() {
        val current = "192.168.169.1:8800"
        val url = "rtsp://${getIpAddress()}:8554/live"
        AlertDialog.Builder(this)
            .setTitle("Input & Stream")
            .setMessage(
                "Kamera FLOW: $current\n" +
                "RTSP URL: $url\n\n" +
                "Anda bisa mendaftarkan URL ini di NVR apa pun (VLC, TinyCam, Frigate, Shinobi, dsb)."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun getIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    val host = addr.hostAddress ?: continue
                    if (!addr.isLoopbackAddress && !addr.isLinkLocalAddress && !host.contains(":")) {
                        return host
                    }
                }
            }
        } catch (_: Exception) {}
        return "127.0.0.1"
    }

    override fun onDestroy() {
        rtspServer?.stop()
        receiver?.stop()
        recorder?.stop()
        super.onDestroy()
    }
}
