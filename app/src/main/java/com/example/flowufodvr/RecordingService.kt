package com.example.flowufodvr

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

class RecordingService(private val ctx: Context) {
    private var fos: FileOutputStream? = null
    private var currentFile: File? = null
    @Volatile var recording = false

    private val dir: File
        get() {
            val base = ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir
            val d = File(base, "FlowUfoDVR")
            if (!d.exists()) d.mkdirs()
            return d
        }

    fun start() {
        if (recording) return
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        currentFile = File(dir, "rekaman_$ts.mjpeg")
        fos = FileOutputStream(currentFile)
        recording = true
    }

    fun stop() {
        recording = false
        try { fos?.close() } catch (_: Exception) {}
        fos = null
    }

    fun writeFrame(jpeg: ByteArray) {
        if (!recording) return
        try {
            fos?.write(jpeg)
            fos?.flush()
        } catch (_: Exception) {}
    }

    fun listFiles(): List<File> =
        dir.listFiles { f -> f.extension == "mjpeg" }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
