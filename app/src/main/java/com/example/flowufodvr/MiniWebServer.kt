package com.example.flowufodvr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicBoolean

class MiniWebServer(
    port: Int,
    private val provider: () -> ByteArray
) : NanoHTTPD(port) {

    @Volatile
    var scale: Int = 1

    fun setScale(s: Int) { scale = s.coerceIn(1, 4) }

    private fun resize(jpeg: ByteArray): ByteArray {
        val s = scale
        if (s <= 1) return jpeg
        return try {
            val src = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg
            val w = (src.width / s).coerceAtLeast(160)
            val h = (src.height / s).coerceAtLeast(90)
            val dst = Bitmap.createScaledBitmap(src, w, h, false)
            val out = ByteArrayOutputStream(16384)
            dst.compress(Bitmap.CompressFormat.JPEG, 70, out)
            if (dst !== src) dst.recycle()
            src.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            jpeg
        }
    }

    override fun serve(session: IHTTPSession): Response {
        return when {
            session.uri == "/" -> newFixedLengthResponse(
                Response.Status.OK, "text/html",
                """
                <!doctype html><html><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>FLOW UFO DVR</title>
                <style>body{background:#111;color:#eee;text-align:center;font-family:sans-serif;margin:0;padding:0}
                img{max-width:100%;border:1px solid #444;display:block;margin:0 auto}
                #bar{padding:6px;font-size:12px;color:#aaa}
                select{background:#222;color:#eee;border:1px solid #555;padding:4px}
                </style></head><body>
                <img id="v" src="/stream">
                <div id="bar">Ketajaman:
                <select id="s">
                  <option value="1">640×360 (asli)</option>
                  <option value="2">480×270</option>
                  <option value="3">320×180 (cepat)</option>
                  <option value="4">240×135 (tercepat)</option>
                </select>
                <span id="fps">0 fps</span>
                </div>
                <script>
                const v = document.getElementById('v');
                const s = document.getElementById('s');
                const f = document.getElementById('fps');
                s.onchange = () => { v.src = '/stream?sc=' + s.value + '&t=' + Date.now(); };
                let n=0, t=performance.now();
                setInterval(()=>{const now=performance.now();f.textContent=Math.round(n*1000/(now-t))+' fps';n=0;t=now;},1000);
                v.onload = ()=>{n++;};
                </script>
                </body></html>
                """.trimIndent()
            )

            session.uri == "/stream" -> {
                val sc = session.parameters["sc"]?.firstOrNull()?.toIntOrNull()
                if (sc != null) setScale(sc)
                streamMjpeg()
            }

            session.uri == "/snapshot" -> {
                val j = resize(provider())
                if (j.isEmpty())
                    newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", "")
                else
                    newFixedLengthResponse(
                        Response.Status.OK, "image/jpeg",
                        ByteArrayInputStream(j), j.size.toLong()
                    )
            }

            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "not found")
        }
    }

    private fun streamMjpeg(): Response {
        val pipeIn = PipedInputStream(32768)
        val pipeOut = PipedOutputStream(pipeIn)
        val alive = AtomicBoolean(true)

        Thread {
            try {
                var lastJpeg: ByteArray? = null
                while (alive.get()) {
                    val src = provider()
                    if (src.isEmpty()) { Thread.sleep(10); continue }
                    val j = resize(src)
                    if (lastJpeg != null && j.contentEquals(lastJpeg)) {
                        Thread.sleep(5); continue
                    }
                    lastJpeg = j
                    pipeOut.write(
                        "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${j.size}\r\n\r\n"
                            .toByteArray()
                    )
                    pipeOut.write(j)
                    pipeOut.write("\r\n".toByteArray())
                    pipeOut.flush()
                    Thread.sleep(16)
                }
            } catch (_: Exception) {
            } finally {
                try { pipeOut.close() } catch (_: Exception) {}
            }
        }.apply { isDaemon = true; start() }

        val resp = newChunkedResponse(
            Response.Status.OK,
            "multipart/x-mixed-replace; boundary=frame",
            pipeIn
        )
        resp.setChunkedTransfer(true)
        return resp
    }
}
