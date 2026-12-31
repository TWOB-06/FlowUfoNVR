package com.example.flowufodvr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.SurfaceHolder
import java.util.concurrent.atomic.AtomicReference

class SurfaceRenderer : SurfaceHolder.Callback {

    private var surfaceHolder: SurfaceHolder? = null
    private val latest = AtomicReference<ByteArray>(ByteArray(0))
    @Volatile private var running = false
    @Volatile var scale: Int = 1

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceHolder = holder
        running = true
        Thread {
            var lastFrame: ByteArray? = null
            while (running) {
                try {
                    val j = latest.getAndSet(ByteArray(0))
                    if (j.isNotEmpty() && j !== lastFrame) {
                        lastFrame = j
                        val bmp = decode(j) ?: continue
                        val canvas = holder.lockCanvas() ?: continue
                        try {
                            canvas.drawBitmap(bmp, 0f, 0f, null)
                        } finally {
                            holder.unlockCanvasAndPost(canvas)
                        }
                        bmp.recycle()
                    } else {
                        Thread.sleep(5)
                    }
                } catch (_: Exception) { Thread.sleep(10) }
            }
        }.apply { isDaemon = true; name = "SurfaceDraw"; start() }
    }

    private fun decode(jpeg: ByteArray): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = scale.coerceIn(1, 4)
        }
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) { running = false }

    fun pushFrame(jpeg: ByteArray) { latest.set(jpeg) }
}
