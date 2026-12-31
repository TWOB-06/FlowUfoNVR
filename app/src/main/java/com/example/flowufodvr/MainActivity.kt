package com.example.flowufodvr

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import java.io.File
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private var receiver: FlowUfoReceiver? = null
    private var rtspServer: RtspMjpegServer? = null
    private var renderer: SurfaceRenderer? = null
    private var recorder: RecordingService? = null
    private lateinit var overlay: TextView
    private lateinit var btnRecord: Button
    private lateinit var videoContainer: FrameLayout
    private lateinit var extraPreviewContainer: LinearLayout

    private var manualRecordActive = false
    private var recordOnActivity = false
    private var sensitivity = 15
    private var activityRecording = false
    private var lastMotionTime = 0L
    private var prevSignature: ByteArray? = null

    companion object {
        private const val MIN_RECORD_MS = 5_000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val tabs = findViewById<TabLayout>(R.id.tabs)
        val pager = findViewById<ViewPager2>(R.id.pager)

        recordOnActivity = SettingsStore.getRecordOnActivity(this)
        sensitivity = SettingsStore.getSensitivity(this)

        receiver = FlowUfoReceiver("192.168.169.1", 8800) { jpeg ->
            renderer?.pushFrame(jpeg)
            handleFrameForActivity(jpeg)
        }
        receiver?.start()

        rtspServer = RtspMjpegServer(8554) {
            receiver?.latestFrame() ?: ByteArray(0)
        }
        rtspServer?.start()

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount(): Int = 2
            override fun getItemViewType(position: Int): Int = position

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val inflater = LayoutInflater.from(parent.context)
                return if (viewType == 0) {
                    LiveHolder(inflater.inflate(R.layout.tab_live, parent, false))
                } else {
                    SettingsHolder(inflater.inflate(R.layout.tab_settings, parent, false))
                }
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                if (holder is LiveHolder) {
                    bindLive(holder)
                } else if (holder is SettingsHolder) {
                    bindSettings(holder)
                }
            }
        }

        pager.adapter = adapter
        TabLayoutMediator(tabs, pager) { tab, position ->
            tab.text = if (position == 0) "Live" else "Setting"
        }.attach()

        applyOrientation(SettingsStore.getOrientation(this))
        applyPortraitLayout()
    }

    private fun bindLive(holder: LiveHolder) {
        val surfaceView: SurfaceView = holder.surface
        videoContainer = holder.videoContainer
        extraPreviewContainer = holder.extraPreviewContainer
        renderer = SurfaceRenderer().also {
            surfaceView.holder.addCallback(it)
            it.scale = SettingsStore.getScale(this)
        }
        overlay = holder.overlay
        btnRecord = holder.btnRecord
        recorder = RecordingService(this)

        overlay.text = "LIVE  |  RTSP: rtsp://${getIpAddress()}:8554/live"
        btnRecord.setOnClickListener { toggleRecord() }
        holder.btnPlayback.setOnClickListener { showPlayback() }
        applyPortraitLayout()
    }

    private fun toggleRecord() {
        val r = recorder ?: return
        if (manualRecordActive) {
            manualRecordActive = false
            activityRecording = false
            r.stop()
            btnRecord.text = "● REC"
            Toast.makeText(this, "Rekaman manual dihentikan", Toast.LENGTH_SHORT).show()
        } else {
            if (activityRecording) {
                activityRecording = false
                r.stop()
            }
            manualRecordActive = true
            val ok = r.start()
            if (ok) {
                btnRecord.text = "■ STOP"
                Toast.makeText(this, "Mulai merekam (manual)", Toast.LENGTH_SHORT).show()
            } else {
                manualRecordActive = false
                Toast.makeText(this, "Gagal mulai merekam", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handleFrameForActivity(jpeg: ByteArray) {
        if (manualRecordActive) {
            recorder?.writeFrame(jpeg)
            return
        }
        if (!recordOnActivity) {
            if (activityRecording) {
                activityRecording = false
                recorder?.stop()
                runOnUiThread { btnRecord.text = "● REC" }
            }
            return
        }

        val now = System.currentTimeMillis()
        val change = frameChangePercent(jpeg)

        if (change > sensitivity) {
            lastMotionTime = now
            if (!activityRecording) {
                val ok = recorder?.start() ?: false
                if (ok) {
                    activityRecording = true
                    runOnUiThread { btnRecord.text = "■ REC (AUTO)" }
                }
            }
        }

        if (activityRecording) {
            recorder?.writeFrame(jpeg)
            if (now - lastMotionTime > MIN_RECORD_MS) {
                activityRecording = false
                recorder?.stop()
                runOnUiThread { btnRecord.text = "● REC" }
                prevSignature = null
            }
        }
    }

    private fun frameChangePercent(jpeg: ByteArray): Int {
        val small = downsampleSignature(jpeg)
        val prev = prevSignature
        prevSignature = small
        if (prev == null || prev.size != small.size) return 100
        var diff = 0
        for (i in small.indices) {
            val d = (small[i].toInt() and 0xFF) - (prev[i].toInt() and 0xFF)
            diff += if (d < 0) -d else d
        }
        val maxDiff = small.size * 255
        return if (maxDiff == 0) 0 else (diff * 100 / maxDiff)
    }

    private fun downsampleSignature(jpeg: ByteArray): ByteArray {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 16
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        }
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
            ?: return ByteArray(0)
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        bmp.recycle()
        val out = ByteArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            out[i] = ((r + g + b) / 3).toByte()
        }
        return out
    }

    private fun showPlayback() {
        val files = recorder?.listFiles() ?: emptyList()
        if (files.isEmpty()) {
            Toast.makeText(this, "Belum ada rekaman", Toast.LENGTH_SHORT).show()
            return
        }
        val names = files.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pilih rekaman")
            .setItems(names) { _, idx ->
                showFileDialog(files[idx])
            }
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun showFileDialog(f: File) {
        AlertDialog.Builder(this)
            .setTitle(f.name)
            .setItems(arrayOf("▶ Putar", "🗑 Hapus")) { _, which ->
                when (which) {
                    0 -> playFile(f)
                    1 -> deleteFile(f)
                }
            }
            .show()
    }

    private fun playFile(f: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", f)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/mp4")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka: ${e.message}\nFile: ${f.absolutePath}", Toast.LENGTH_LONG).show()
        }
    }

    private fun deleteFile(f: File) {
        AlertDialog.Builder(this)
            .setTitle("Hapus rekaman?")
            .setMessage(f.name)
            .setPositiveButton("Hapus") { _, _ ->
                val ok = f.delete()
                if (ok) Toast.makeText(this, "Dihapus", Toast.LENGTH_SHORT).show()
                else Toast.makeText(this, "Gagal menghapus", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun bindSettings(holder: SettingsHolder) {
        val scaleVal = SettingsStore.getScale(this)
        val options = arrayOf("640×360 (asli)", "480×270", "320×180", "240×135")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, options)
        holder.scaleSpinner.adapter = adapter
        holder.scaleSpinner.setSelection((scaleVal - 1).coerceIn(0, 3))

        when (SettingsStore.getOrientation(this)) {
            "portrait" -> holder.radioPortrait.isChecked = true
            "landscape" -> holder.radioLandscape.isChecked = true
            else -> holder.radioAuto.isChecked = true
        }

        holder.cbRecordOnActivity.isChecked = SettingsStore.getRecordOnActivity(this)
        holder.etSensitivity.setText(SettingsStore.getSensitivity(this).toString())
        holder.inputUrls.setText(SettingsStore.getInputUrls(this))

        holder.btnSave.setOnClickListener {
            val scale = holder.scaleSpinner.selectedItemPosition + 1
            SettingsStore.setScale(this, scale)
            renderer?.scale = scale

            val orient = when {
                holder.radioPortrait.isChecked -> "portrait"
                holder.radioLandscape.isChecked -> "landscape"
                else -> "auto"
            }
            SettingsStore.setOrientation(this, orient)
            applyOrientation(orient)
            applyPortraitLayout()

            val roa = holder.cbRecordOnActivity.isChecked
            recordOnActivity = roa
            SettingsStore.setRecordOnActivity(this, roa)

            val sens = holder.etSensitivity.text.toString().toIntOrNull() ?: 15
            sensitivity = sens.coerceIn(1, 100)
            SettingsStore.setSensitivity(this, sensitivity)

            SettingsStore.setInputUrls(this, holder.inputUrls.text.toString())
            Toast.makeText(this, "Setting disimpan", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyOrientation(mode: String) {
        requestedOrientation = when (mode) {
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun applyPortraitLayout() {
        if (!::videoContainer.isInitialized) return
        val isPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val screenH = resources.displayMetrics.heightPixels
        val lp = videoContainer.layoutParams as LinearLayout.LayoutParams
        if (isPortrait) {
            lp.height = (screenH * 0.45f).toInt()
            lp.weight = 0f
        } else {
            lp.height = 0
            lp.weight = 1f
        }
        videoContainer.layoutParams = lp
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPortraitLayout()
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

    class LiveHolder(v: View) : RecyclerView.ViewHolder(v) {
        val videoContainer: FrameLayout = v.findViewById(R.id.videoContainer)
        val extraPreviewContainer: LinearLayout = v.findViewById(R.id.extraPreviewContainer)
        val surface: SurfaceView = v.findViewById(R.id.surface)
        val overlay: TextView = v.findViewById(R.id.overlay)
        val btnRecord: Button = v.findViewById(R.id.btnRecord)
        val btnPlayback: Button = v.findViewById(R.id.btnPlayback)
    }

    class SettingsHolder(v: View) : RecyclerView.ViewHolder(v) {
        val orientationGroup: RadioGroup = v.findViewById(R.id.orientationGroup)
        val radioPortrait: RadioButton = v.findViewById(R.id.radioPortrait)
        val radioLandscape: RadioButton = v.findViewById(R.id.radioLandscape)
        val radioAuto: RadioButton = v.findViewById(R.id.radioAuto)
        val scaleSpinner: Spinner = v.findViewById(R.id.scaleSpinner)
        val cbRecordOnActivity: CheckBox = v.findViewById(R.id.cbRecordOnActivity)
        val etSensitivity: EditText = v.findViewById(R.id.etSensitivity)
        val inputUrls: EditText = v.findViewById(R.id.inputUrls)
        val btnSave: Button = v.findViewById(R.id.btnSaveSettings)
    }
}
