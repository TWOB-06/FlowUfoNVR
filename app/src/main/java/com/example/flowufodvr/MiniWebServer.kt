package com.example.flowufodvr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import fi.iki.elonen.NanoHTTPD
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

class MiniWebServer(
    private val httpPort: Int,
    private val wsPort: Int,
    private val provider: () -> ByteArray
) {
    private var http: HttpServer? = null
    private var ws: WsServer? = null

    @Volatile
    var scale: Int = 1   // 1 = 640x360, 2 = 480x270, 3 = 320x180, 4 = 240x135

    fun setScale(s: Int) { scale = s.coerceIn(1, 4) }

    fun start() {
        http = HttpServer(httpPort, provider, this).also { it.start() }
        ws = WsServer(wsPort, provider, this).also { it.start() }
    }

    fun stop() {
        try { http?.stop() } catch (_: Exception) {}
        try { ws?.stop(1000) } catch (_: Exception) {}
    }

    // Downscale JPEG sesuai skala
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
            src.recycle()
            if (dst !== src) dst.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            jpeg
        }
    }

    private class HttpServer(
        port: Int,
        private val provider: () -> ByteArray,
        private val owner: MiniWebServer
    ) : NanoHTTPD(port) {
        override fun serve(session: IHTTPSession): Response {
            val uri = session.uri
            return when {
                uri == "/" -> newFixedLengthResponse(Response.Status.OK, "text/html", HTML)
                uri == "/snapshot" -> {
                    val j = provider()
                    if (j.isEmpty())
                        newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", "")
                    else
                        newFixedLengthResponse(
                            Response.Status.OK, "image/jpeg",
                            ByteArrayInputStream(j), j.size.toLong()
                        )
                }
                uri.startsWith("/scale") -> {
                    val q = session.parameters["v"]?.firstOrNull()?.toIntOrNull() ?: 1
                    owner.setScale(q)
                    newFixedLengthResponse(Response.Status.OK, "text/plain", "scale=$q")
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "not found")
            }
        }
    }

    private class WsServer(
        port: Int,
        private val provider: () -> ByteArray,
        private val owner: MiniWebServer
    ) : WebSocketServer(InetSocketAddress(port)) {

        private val frameCounter = AtomicInteger(0)
        private var lastSentCounter = -1

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {}
        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {}
        override fun onMessage(conn: WebSocket, message: String) {}
        override fun onMessage(conn: WebSocket, message: ByteBuffer) {}
        override fun onError(conn: WebSocket?, ex: Exception?) {}

        override fun onStart() {
            Thread {
                var lastJpeg: ByteArray? = null
                while (true) {
                    try {
                        val j = provider()
                        if (j.isNotEmpty() && lastJpeg !== j) {
                            lastJpeg = j
                            val out = owner.resize(j)
                            val buf = ByteBuffer.wrap(out)
                            connections.forEach { c ->
                                if (c.isOpen) {
                                    try { c.send(buf) } catch (_: Exception) {}
                                }
                            }
                        }
                        Thread.sleep(5)
                    } catch (_: Exception) {
                        Thread.sleep(50)
                    }
                }
            }.apply { isDaemon = true; start() }
        }
    }

    companion object {
        private val HTML = """
<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>FLOW UFO DVR</title>
<style>
body{background:#111;color:#eee;font-family:sans-serif;margin:0;padding:0;text-align:center}
canvas{max-width:100%;height:auto;border:1px solid #444;display:block;margin:0 auto}
#bar{padding:6px;font-size:12px;color:#aaa}
select{background:#222;color:#eee;border:1px solid #555;padding:4px}
</style>
</head>
<body>
<canvas id="c"></canvas>
<div id="bar">
  Ketajaman:
  <select id="scale">
    <option value="1">640×360 (asli)</option>
    <option value="2">480×270</option>
    <option value="3">320×180 (cepat)</option>
    <option value="4">240×135 (tercepat)</option>
  </select>
  <span id="status">Menghubungkan...</span>
</div>
<script>
const canvas = document.getElementById('c');
const ctx = canvas.getContext('2d');
const statusEl = document.getElementById('status');
const scaleSel = document.getElementById('scale');
let ws;
let lastTime = performance.now(), frames = 0;
let pending = false;
let lastBinary = null;

scaleSel.onchange = () => {
    fetch('/scale?v=' + scaleSel.value).catch(()=>{});
};

function connect() {
    ws = new WebSocket('ws://' + location.hostname + ':8081');
    ws.binaryType = 'arraybuffer';
    ws.onopen = () => { statusEl.textContent = 'Terhubung'; };
    ws.onclose = () => { statusEl.textContent = 'Terputus — reconnect...'; setTimeout(connect, 1000); };
    ws.onerror = () => { statusEl.textContent = 'Error'; };
    ws.onmessage = (e) => {
        lastBinary = e.data;
        draw();
    };
}

const img = new Image();
let currentUrl = null;

function draw() {
    if (pending || !lastBinary) return;
    pending = true;
    const data = lastBinary;
    lastBinary = null;
    const blob = new Blob([data], {type: 'image/jpeg'});
    const url = URL.createObjectURL(blob);
    img.onload = () => {
        if (canvas.width !== img.naturalWidth) canvas.width = img.naturalWidth;
        if (canvas.height !== img.naturalHeight) canvas.height = img.naturalHeight;
        ctx.drawImage(img, 0, 0);
        URL.revokeObjectURL(url);
        pending = false;
        frames++;
        const now = performance.now();
        if (now - lastTime >= 1000) {
            statusEl.textContent = frames + ' fps';
            frames = 0;
            lastTime = now;
        }
        if (lastBinary) draw();
    };
    img.onerror = () => {
        URL.revokeObjectURL(url);
        pending = false;
    };
    img.src = url;
}

connect();
</script>
</body>
</html>
""".trimIndent()
    }
}
