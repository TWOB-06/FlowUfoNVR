package com.example.flowufodvr

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.OutputStream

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
        val resp = newChunkedResponse(
            Response.Status.OK,
            "multipart/x-mixed-replace; boundary=frame",
            null
        )
        resp.setChunkedTransfer(true)
        return object : Response(
            Response.Status.OK,
            "multipart/x-mixed-replace; boundary=frame",
            null, -1
        ) {
            override fun send(outputStream: OutputStream) {
                var lastSize = 0
                while (true) {
                    val j = provider()
                    if (j.isEmpty() || j.size == lastSize) {
                        try { Thread.sleep(8) } catch (_: InterruptedException) { break }
                        continue
                    }
                    lastSize = j.size
                    try {
                        outputStream.write("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${j.size}\r\n\r\n".toByteArray())
                        outputStream.write(j)
                        outputStream.write("\r\n".toByteArray())
                        outputStream.flush()
                    } catch (_: Exception) { break }
                    try { Thread.sleep(16) } catch (_: InterruptedException) { break }
                }
            }
        }
    }
}
