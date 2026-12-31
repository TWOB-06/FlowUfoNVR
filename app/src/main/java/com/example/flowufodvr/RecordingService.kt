package com.example.flowufodvr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Environment
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.*

class RecordingService(private val ctx: Context) {
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var width = 640
    private var height = 360
    private var frameRate = 25
    private var bitrate = 2_000_000
    @Volatile var recording = false
    private var currentFile: File? = null
    private val lock = Any()
    private var ptsUs = 0L

    private val dir: File
        get() {
            val base = ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir
            val d = File(base, "FlowUfoDVR")
            if (!d.exists()) d.mkdirs()
            return d
        }

    fun start(): Boolean {
        synchronized(lock) {
            if (recording) return true
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            currentFile = File(dir, "rekaman_$ts.mp4")
            return try {
                val format = MediaFormat.createVideoFormat("video/avc", width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                }
                val c = MediaCodec.createEncoderByType("video/avc")
                c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                c.start()
                val m = MediaMuxer(currentFile!!.absolutePath,
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                codec = c
                muxer = m
                trackIndex = -1
                muxerStarted = false
                ptsUs = 0L
                recording = true
                true
            } catch (_: Exception) {
                recording = false
                false
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!recording) return
            recording = false
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            codec = null
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            muxer = null
            muxerStarted = false
        }
    }

    fun writeFrame(jpeg: ByteArray) {
        synchronized(lock) {
            if (!recording) return
            val c = codec ?: return
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
            val w = bmp.width
            val h = bmp.height
            if (w != width || h != height) {
                // ukuran berubah — restart encoder
                stop()
                width = w; height = h
                start()
                return
            }
            val nv21 = bitmapToNv21(bmp)
            bmp.recycle()
            try {
                val inIdx = c.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val input = c.getInputBuffer(inIdx) ?: return
                    input.clear()
                    input.put(nv21)
                    c.queueInputBuffer(inIdx, 0, nv21.size, ptsUs, 0)
                    ptsUs += 1_000_000L / frameRate
                }
                drain(false)
            } catch (_: Exception) {}
        }
    }

    private fun drain(end: Boolean) {
        val c = codec ?: return
        val m = muxer ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIdx = c.dequeueOutputBuffer(info, 0)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = m.addTrack(c.outputFormat)
                        m.start()
                        muxerStarted = true
                    }
                }
                outIdx >= 0 -> {
                    val out = c.getOutputBuffer(outIdx)
                    if (out != null) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            info.size = 0
                        }
                        if (info.size > 0 && muxerStarted) {
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            m.writeSampleData(trackIndex, out, info)
                        }
                    }
                    c.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /** Konversi Bitmap ARGB_8888 ke NV21 (YUV420 semi-planar, format yang umum untuk encoder AVC). */
    private fun bitmapToNv21(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        val yuv = ByteArray(w * h * 3 / 2)
        var yIdx = 0
        var uvIdx = w * h
        for (j in 0 until h) {
            for (i in 0 until w) {
                val c = argb[j * w + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIdx++] = y.coerceIn(0, 255).toByte()
            }
        }
        for (j in 0 until h step 2) {
            for (i in 0 until w step 2) {
                val idx = j * w + i
                val c1 = argb[idx]
                val r = (c1 shr 16) and 0xFF
                val g = (c1 shr 8) and 0xFF
                val b = c1 and 0xFF
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                yuv[uvIdx++] = v.coerceIn(0, 255).toByte()
                yuv[uvIdx++] = u.coerceIn(0, 255).toByte()
            }
        }
        return yuv
    }

    fun listFiles(): List<File> =
        dir.listFiles { f -> f.extension == "mp4" }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
