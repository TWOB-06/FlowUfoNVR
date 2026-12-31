package com.example.flowufodvr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Environment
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
    private var bitrate = 1_500_000
    @Volatile var recording = false
    private var currentFile: File? = null
    private val frameLock = Any()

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
        currentFile = File(dir, "rekaman_$ts.mp4")
        try {
            val format = MediaFormat.createVideoFormat("video/avc", width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            codec = MediaCodec.createEncoderByType("video/avc")
            codec?.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec?.start()
            muxer = MediaMuxer(currentFile!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            trackIndex = -1
            muxerStarted = false
            recording = true
        } catch (e: Exception) {
            recording = false
            codec?.release()
            codec = null
            muxer?.release()
            muxer = null
        }
    }

    fun stop() {
        synchronized(frameLock) {
            recording = false
            try {
                codec?.let {
                    it.stop()
                    it.release()
                }
            } catch (_: Exception) {}
            codec = null
            try {
                if (muxerStarted) muxer?.stop()
            } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            muxer = null
            muxerStarted = false
        }
    }

    fun writeFrame(jpeg: ByteArray) {
        if (!recording) return
        synchronized(frameLock) {
            if (!recording) return
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
            val w = bmp.width
            val h = bmp.height
            if (w != width || h != height) {
                width = w
                height = h
            }
            val yuv = rgbToYuv420(bmp)
            bmp.recycle()

            try {
                val c = codec ?: return
                val inIdx = c.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val input = c.getInputBuffer(inIdx) ?: return
                    input.clear()
                    input.put(yuv)
                    c.queueInputBuffer(inIdx, 0, yuv.size,
                        System.nanoTime() / 1000, 0)
                }
                drain(false)
            } catch (_: Exception) {}
        }
    }

    private fun drain(endOfStream: Boolean) {
        val c = codec ?: return
        val info = MediaCodec.BufferInfo()
        val m = muxer ?: return
        while (true) {
            val outIdx = c.dequeueOutputBuffer(info, 0)
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) break
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxerStarted) {
                    trackIndex = m.addTrack(c.outputFormat)
                    m.start()
                    muxerStarted = true
                }
            } else if (outIdx >= 0) {
                val out = c.getOutputBuffer(outIdx) ?: continue
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    info.size = 0
                }
                if (info.size != 0 && muxerStarted) {
                    out.position(info.offset)
                    out.limit(info.offset + info.size)
                    m.writeSampleData(trackIndex, out, info)
                }
                c.releaseOutputBuffer(outIdx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else {
                break
            }
        }
    }

    private fun rgbToYuv420(bmp: Bitmap): ByteArray {
        val w = bmp.width
        val h = bmp.height
        val argb = IntArray(w * h)
        bmp.getPixels(argb, 0, w, 0, 0, w, h)
        val yuv = ByteArray(w * h * 3 / 2)
        var yIndex = 0
        var uvIndex = w * h
        for (j in 0 until h) {
            for (i in 0 until w) {
                val c = argb[j * w + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIndex++] = y.coerceIn(0, 255).toByte()
                if (j % 2 == 0 && i % 2 == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    yuv[uvIndex++] = u.coerceIn(0, 255).toByte()
                    yuv[uvIndex++] = v.coerceIn(0, 255).toByte()
                }
            }
        }
        return yuv
    }

    fun listFiles(): List<File> =
        dir.listFiles { f -> f.extension == "mp4" }?.sortedByDescending { it.lastModified() } ?: emptyList()
}
