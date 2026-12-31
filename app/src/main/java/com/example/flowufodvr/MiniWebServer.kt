package com.example.flowufodvr

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicBoolean

class MiniWebServer(
    port: Int,
    private val provider: () -> ByteArray
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        return when (session.uri) {
            "/" -> newFixedLengthResponse(
                Response.Status.OK, "text/html",
                """
                <!doctype html><html><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>FLOW UFO DVR</title>
                <style>body{background:#111;color:#eee;text-align:center;font-family:sans-serif;margin:0;padding:1em}
                img{max-width:100%;border:1px solid #444}</style></head><body>
                <h3>FLOW UFO — Live</h3>
                <img src="/stream">
                </body></html>
                """.trimIndent()
            )
            "/stream" -> streamMjpeg()
            "/snapshot" -> {
                val j = provider()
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
        val pipeIn = PipedInputStream(32768)   // buffer kecil agar tidak menumpuk
        val pipeOut = PipedOutputStream(pipeIn)
        val alive = AtomicBoolean(true)

        Thread {
            try {
                var lastJpeg: ByteArray? = null
                while (alive.get()) {
                    val j = provider()
                    if (j.isEmpty() || (lastJpeg != null && j.contentEquals(lastJpeg))) {
                        Thread.sleep(5)
                        continue
                    }
                    lastJpeg = j
                    pipeOut.write(
                        "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${j.size}\r\n\r\n"
                            .toByteArray()
                    )
                    pipeOut.write(j)
                    pipeOut.write("\r\n".toByteArray())
                    pipeOut.flush()
                    Thread.sleep(25)   // ~40 fps max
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
