package com.example.flowufodvr

import android.util.Log
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class RtspMjpegServer(
    private val port: Int = 8554,
    private val frameProvider: () -> ByteArray
) {
    private val TAG = "RtspMjpeg"
    private var serverSocket: ServerSocket? = null
    @Volatile private var running = false
    private val clients = CopyOnWriteArrayList<Client>()

    fun start() {
        running = true
        Thread {
            try {
                serverSocket = ServerSocket(port)
                Log.i(TAG, "RTSP listening on :$port")
                while (running) {
                    val s = serverSocket?.accept() ?: break
                    Thread { handleClient(s) }.apply { isDaemon = true; start() }
                }
            } catch (e: Exception) {
                if (running) Log.e(TAG, "server error", e)
            }
        }.apply { isDaemon = true; name = "RtspAccept"; start() }

        Thread {
            var ts = 0
            while (running) {
                try {
                    val frame = frameProvider()
                    if (frame.isNotEmpty()) {
                        for (c in clients) {
                            if (c.playing) c.sendMjpegRtpFragmented(frame)
                        }
                        ts += 3600
                    }
                    Thread.sleep(40)
                } catch (_: Exception) {
                    Thread.sleep(50)
                }
            }
        }.apply { isDaemon = true; name = "RtspRtpSender"; start() }
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        for (c in clients) c.close()
        clients.clear()
    }

    private fun handleClient(socket: Socket) {
        val client = Client(socket)
        clients.add(client)
        try {
            client.run()
        } catch (e: Exception) {
            Log.d(TAG, "client closed: ${e.message}")
        } finally {
            clients.remove(client)
            client.close()
        }
    }

    inner class Client(private val socket: Socket) {
        private val inp = BufferedReader(
            InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1)
        )
        private val out = BufferedOutputStream(socket.getOutputStream())
        private val rtpSocket = DatagramSocket()
        private var clientRtpPort = 0
        private val sessionId = "12345678"
        @Volatile var playing = false
        private var rtpSeq = 0
        private var rtpTs = 0

        fun run() {
            while (running && !socket.isClosed) {
                val request = readRequest() ?: break
                val cseq = request.headers["cseq"] ?: "1"
                val method = request.startLine.split(" ").firstOrNull() ?: ""

                when (method) {
                    "OPTIONS" -> send(
                        "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                        "Public: OPTIONS, DESCRIBE, SETUP, PLAY, TEARDOWN\r\n\r\n"
                    )
                    "DESCRIBE" -> {
                        val sdp = buildSdp()
                        send(
                            "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                            "Content-Base: rtsp://${socket.localAddress.hostAddress}:$port/live/\r\n" +
                            "Content-Type: application/sdp\r\n" +
                            "Content-Length: ${sdp.toByteArray().size}\r\n\r\n$sdp"
                        )
                    }
                    "SETUP" -> {
                        val transport = request.headers["transport"] ?: ""
                        clientRtpPort = Regex("client_port=(\\d+)")
                            .find(transport)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        send(
                            "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                            "Transport: RTP/AVP/UDP;unicast;client_port=$clientRtpPort-$clientRtpPort;server_port=0-1\r\n" +
                            "Session: $sessionId\r\n\r\n"
                        )
                    }
                    "PLAY" -> {
                        playing = true
                        send(
                            "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                            "Session: $sessionId\r\n" +
                            "RTP-Info: url=rtsp://${socket.localAddress.hostAddress}:$port/live;seq=$rtpSeq;rtptime=$rtpTs\r\n\r\n"
                        )
                    }
                    "TEARDOWN" -> {
                        playing = false
                        send("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n\r\n")
                        return
                    }
                    else -> send("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n\r\n")
                }
            }
        }

        private fun buildSdp(): String {
            return "v=0\r\n" +
                   "o=- 0 0 IN IP4 ${socket.localAddress.hostAddress}\r\n" +
                   "s=FLOW UFO DVR\r\n" +
                   "t=0 0\r\n" +
                   "a=tool:FlowUfoDvr\r\n" +
                   "m=video 0 RTP/AVP 26\r\n" +
                   "a=rtpmap:26 JPEG/90000\r\n" +
                   "a=framerate:25\r\n" +
                   "a=control:*\r\n"
        }

        fun sendMjpegRtpFragmented(jpeg: ByteArray) {
            if (clientRtpPort == 0 || jpeg.isEmpty()) return
            try {
                val addr = socket.inetAddress
                val maxPayload = 1400
                val jpegHeader = ByteArray(8)
                jpegHeader[0] = 0
                jpegHeader[4] = 0
                jpegHeader[5] = 50
                val dims = readJpegDims(jpeg)
                jpegHeader[6] = (dims.first / 8).coerceIn(0, 255).toByte()
                jpegHeader[7] = (dims.second / 8).coerceIn(0, 255).toByte()

                var offset = 0
                val total = jpeg.size
                val baseSeq = rtpSeq
                val baseTs = rtpTs
                while (offset < total) {
                    val chunkSize = minOf(maxPayload, total - offset)
                    val pkt = ByteArray(12 + 8 + chunkSize)
                    pkt[0] = 0x80.toByte()
                    pkt[1] = 26
                    pkt[2] = ((baseSeq shr 8) and 0xFF).toByte()
                    pkt[3] = (baseSeq and 0xFF).toByte()
                    pkt[4] = ((baseTs shr 24) and 0xFF).toByte()
                    pkt[5] = ((baseTs shr 16) and 0xFF).toByte()
                    pkt[6] = ((baseTs shr 8) and 0xFF).toByte()
                    pkt[7] = (baseTs and 0xFF).toByte()
                    pkt[8] = 0x12; pkt[9] = 0x34.toByte(); pkt[10] = 0x56; pkt[11] = 0x78

                    System.arraycopy(jpegHeader, 0, pkt, 12, 8)
                    pkt[13] = ((offset shr 16) and 0xFF).toByte()
                    pkt[14] = ((offset shr 8) and 0xFF).toByte()
                    pkt[15] = (offset and 0xFF).toByte()

                    System.arraycopy(jpeg, offset, pkt, 20, chunkSize)
                    rtpSocket.send(DatagramPacket(pkt, pkt.size, addr, clientRtpPort))

                    offset += chunkSize
                    rtpSeq = (rtpSeq + 1) and 0xFFFF
                }
                rtpTs += 3600
            } catch (_: Exception) {}
        }

        private fun readJpegDims(jpeg: ByteArray): Pair<Int, Int> {
            var i = 2
            val limit = jpeg.size - 9
            while (i < limit) {
                if ((jpeg[i].toInt() and 0xFF) != 0xFF) {
                    i += 1
                    continue
                }
                val marker = jpeg[i + 1].toInt() and 0xFF
                if (marker == 0xC0 || marker == 0xC2) {
                    val h = ((jpeg[i + 5].toInt() and 0xFF) shl 8) or
                            (jpeg[i + 6].toInt() and 0xFF)
                    val w = ((jpeg[i + 7].toInt() and 0xFF) shl 8) or
                            (jpeg[i + 8].toInt() and 0xFF)
                    return Pair(w, h)
                }
                val len = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or
                          (jpeg[i + 3].toInt() and 0xFF)
                i += 2 + len
            }
            return Pair(640, 360)
        }

        fun close() {
            playing = false
            try { socket.close() } catch (_: Exception) {}
            try { rtpSocket.close() } catch (_: Exception) {}
        }

        private fun readRequest(): Request? {
            val startLine = inp.readLine() ?: return null
            if (startLine.isEmpty()) return null
            val headers = HashMap<String, String>()
            while (true) {
                val line = inp.readLine() ?: return null
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] =
                        line.substring(idx + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength > 0) {
                val body = CharArray(contentLength)
                inp.read(body)
            }
            return Request(startLine, headers)
        }

        private fun send(s: String) {
            out.write(s.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
    }

    data class Request(val startLine: String, val headers: Map<String, String>)
}
