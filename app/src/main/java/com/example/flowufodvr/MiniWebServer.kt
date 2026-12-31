package com.example.flowufodvr

import fi.iki.elonen.NanoHTTPD
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer

class MiniWebServer(
    private val httpPort: Int,
    private val wsPort: Int,
    private val provider: () -> ByteArray
) {
    private var http: HttpServer? = null
    private var ws: WsServer? = null

    fun start() {
        http = HttpServer(httpPort).also { it.start() }
        ws = WsServer(wsPort, provider).also { it.start() }
    }

    fun stop() {
        try { http?.stop() } catch (_: Exception) {}
        try { ws?.stop(1000) } catch (_: Exception) {}
    }

    // ── HTTP server (halaman + snapshot) ─────────────────────
    private class HttpServer(port: Int) : NanoHTTPD(port) {
        override fun serve(session: IHTTPSession): Response {
            return when (session.uri) {
                "/" -> newFixedLengthResponse(
                    Response.Status.OK, "text/html",
                    HTML
                )
                "/snapshot" -> {
                    val j = (this@MiniWebServer_holder_provider)()
                    newFixedLengthResponse(Response.Status.OK, "text/plain", "")
                }
                else -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "not found")
            }
        }
    }

    // placeholder supaya compiler tidak komplain; tidak dipakai
    private val MiniWebServer_holder_provider: () -> ByteArray = { ByteArray(0) }

    // ── WebSocket server (stream biner) ──────────────────────
    private class WsServer(
        port: Int,
        private val provider: () -> ByteArray
    ) : WebSocketServer(InetSocketAddress(port)) {

        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {}

        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {}

        override fun onMessage(conn: WebSocket, message: String) {}

        override fun onMessage(conn: WebSocket, message: ByteBuffer) {}

        override fun onError(conn: WebSocket?, ex: Exception?) {}

        override fun onStart() {
            // Kirim frame terbaru ke semua klien yang terbuka
            Thread {
                var lastJpeg: ByteArray? = null
                while (true) {
                    try {
                        val j = provider()
                        if (j.isNotEmpty() && (lastJpeg == null || !j.contentEquals(lastJpeg))) {
                            lastJpeg = j
                            val buf = ByteBuffer.wrap(j)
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
body{background:#111;color:#eee;text-align:center;font-family:sans-serif;margin:0;padding:0}
canvas{max-width:100%;height:auto;border:1px solid #444;display:block;margin:0 auto}
#status{font-size:12px;color:#888;padding:4px}
</style>
</head>
<body>
<canvas id="c"></canvas>
<div id="status">Menghubungkan...</div>
<script>
const canvas = document.getElementById('c');
const ctx = canvas.getContext('2d');
const statusEl = document.getElementById('status');
let ws;
let lastTime = 0, frames = 0, fps = 0;
let pending = false;
let lastBinary = null;

function connect() {
    ws = new WebSocket('ws://' + location.hostname + ':8081');
    ws.binaryType = 'arraybuffer';
    ws.onopen = () => { statusEl.textContent = 'Terhubung'; };
    ws.onclose = () => { statusEl.textContent = 'Terputus — reconnect...'; setTimeout(connect, 1000); };
    ws.onerror = (e) => { statusEl.textContent = 'Error'; };
    ws.onmessage = (e) => {
        lastBinary = e.data;
        draw();
    };
}

function draw() {
    if (pending || !lastBinary) return;
    pending = true;
    const data = lastBinary;
    lastBinary = null;
    createImageBitmap(new Blob([data], {type: 'image/jpeg'})).then(bmp => {
        if (canvas.width !== bmp.width) canvas.width = bmp.width;
        if (canvas.height !== bmp.height) canvas.height = bmp.height;
        ctx.drawImage(bmp, 0, 0);
        bmp.close();
        pending = false;
        frames++;
        const now = performance.now();
        if (now - lastTime >= 1000) {
            fps = frames;
            frames = 0;
            lastTime = now;
            statusEl.textContent = fps + ' fps';
        }
        if (lastBinary) draw();
    }).catch(() => { pending = false; });
}

connect();
</script>
</body>
</html>
""".trimIndent()
    }
}
