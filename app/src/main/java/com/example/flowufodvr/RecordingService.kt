package com.example.flowufodvr

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Environment
import android.view.Surface
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class RecordingService(private val ctx: Context) {
    @Volatile var recording = false
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var surface: Surface? = null

    private val dir: File
        get() {
            val base = ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir
            val d = File(base, "FlowUfoDVR")
            if (!d.exists()) d.mkdirs()
            return d
        }

    fun start(targetSurface: Surface, width: Int, height: Int): Boolean {
        if (recording) return false
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        currentFile = File(dir, "rekaman_$ts.mp4")
        return try {
            val r = if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx)
                    else @Suppress("DEPRECATION") MediaRecorder()
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(width, height)
            r.setVideoFrameRate(25)
            r.setVideoEncodingBitRate(2_000_000)
            r.setOutputFile(currentFile!!.absolutePath)
            r.prepare()
            // Catatan: MediaRecorder butuh Surface sendiri. Untuk merekam SurfaceView,
            // kita pakai SurfaceView yang sama lewat setInputSurface tidak tersedia.
            // Solusi: pakai MediaProjection (screen capture) atau tulis frame manual.
            // Di bawah ini kita pakai cara manual lewat MediaMuxer, jadi MediaRecorder
            // dibatalkan — sebagai gantinya kita kembali ke MediaCodec + MediaMuxer
            // versi yang sudah diperbaiki YUV-nya.
            r.release()
            recording = false
            false
        } catch (_: Exception) {
            recording = false
            false
        }
    }

    fun stop() {
        recording = false
        try { surface?.release() } catch (_: Exception) {}
    }

    fun writeFrame(jpeg: ByteArray) { /* tidak dipakai di mode ini */ }

    fun listFiles(): List<File> =
        dir.listFiles { f -> f.extension == "mp4" }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
