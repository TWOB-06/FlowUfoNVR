package com.example.flowufodvr

import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * RTSP 1.0 server minimal untuk stream MJPEG.
 * URL: rtsp://<ip>:8554/live
 * Format: RTP payload type 26 (JPEG), RFC 2435.
 */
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

        // Thread pengirim RTP untuk tiap klien yang sudah PLAY
        Thread {
            var seq = 0
            var ts = 0
            while (running) {
                try {
                    val frame = frameProvider()
                    if (frame.isNotEmpty()) {
                        for (c in clients) {
                            if (c.playing) {
                                c.sendMjpegRtp(frame, seq++, ts)
                            }
                        }
                        ts += 3600  // 90kHz clock, ~25fps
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
        private val inp = BufferedInputStream(socket.getInputStream())
        private val out = BufferedOutputStream(socket.getOutputStream())
        private val rtpSocket = java.net.DatagramSocket()
        private var clientRtpPort = 0
        private var sessionId = "12345678"
        @Volatile var playing = false
        private var frameCount = 0
        private var tsBase = 0

        fun run() {
            while (running && !socket.isClosed) {
                val request = readRequest() ?: break
                val cseq = request.lines.firstOrNull { it.startsWith("CSeq:", true) }
                    ?.substringAfter(":")?.trim() ?: "1"
                val method = request.lines.first().split(" ")[0]

                when (method) {
                    "OPTIONS" -> {
                        send("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nPublic: OPTIONS, DESCRIBE, SETUP, PLAY, TEARDOWN\r\n\r\n")
                    }
                    "DESCRIBE" -> {
                        val sdp = buildSdp()
                        send("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                             "Content-Base: rtsp://${socket.localAddress.hostAddress}:$port/live/\r\n" +
                             "Content-Type: application/sdp\r\n" +
                             "Content-Length: ${sdp.length}\r\n\r\n$sdp")
                    }
                    "SETUP" -> {
                        val transport = request.headers["transport"] ?: ""
                        clientRtpPort = Regex("client_port=(\\d+)").find(transport)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        send("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                             "Transport: RTP/AVP/UDP;unicast;client_port=$clientRtpPort-$clientRtpPort;server_port=0-1\r\n" +
                             "Session: $sessionId\r\n\r\n")
                    }
                    "PLAY" -> {
                        playing = true
                        send("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                             "Session: $sessionId\r\nRTP-Info: url=rtsp://${socket.localAddress.hostAddress}:$port/live\r\n\r\n")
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
                   "o=- 0 0 IN IP4 127.0.0.1\r\n" +
                   "s=FLOW UFO DVR\r\n" +
                   "t=0 0\r\n" +
                   "m=video 0 RTP/AVP 26\r\n" +
                   "a=control:trackID=0\r\n" +
                   "a=rtpmap:26 JPEG/90000\r\n" +
                   "a=framerate:25\r\n" +
                   "a=x-dimensions:640,360\r\n"
        }

        fun sendMjpegRtp(jpeg: ByteArray, seq: Int, ts: Int) {
            if (clientRtpPort == 0) return
            try {
                val addr = socket.inetAddress
                // Header RTP + JPEG header (RFC 2435)
                val header = ByteArray(12 + 8)
                header[0] = 0x80.toByte()          // V=2
                header[1] = 26                      // PT=26 JPEG
                header[2] = ((seq shr 8) and 0xFF).toByte()
                header[3] = (seq and 0xFF).toByte()
                header[4] = ((ts shr 24) and 0xFF).toByte()
                header[5] = ((ts shr 16) and 0xFF).toByte()
                header[6] = ((ts shr 8) and 0xFF).toByte()
                header[7] = (ts and 0xFF).toByte()
                header[8] = 0x12; header[9] = 0x34.toByte(); header[10] = 0x56; header[11] = 0x78

                // JPEG header 8 byte (RFC 2435)
                header[12] = 0     // type-specific
                header[13] = 0     // 0 = whole frame, no fragmentation for now
                header[14] = ((jpeg.size shr 16) and 0xFF).toByte()
                header[15] = ((jpeg.size shr 8) and 0xFF).toByte()
                header[16] = (jpeg.size and 0xFF).toByte()
                header[17] = 0     // type
                header[18] = 0     // Q
                header[19] = 0     // width/8
                header[20] = 0     // height/8

                val pkt = ByteArray(header.size - 8 + jpeg.size)
                System.arraycopy(header, 0, pkt, 0, 12)
                // 8-byte JPEG header simplified: copy 8 byte mulai offset 12
                System.arraycopy(header, 12, pkt, 12, 8)
                System.arraycopy(jpeg, 0, pkt, 20, jpeg.size)

                val dgram = java.net.DatagramPacket(pkt, pkt.size, addr, clientRtpPort)
                rtpSocket.send(dgram)
                frameCount++
            } catch (_: Exception) {}
        }

        fun close() {
            playing = false
            try { socket.close() } catch (_: Exception) {}
            try { rtpSocket.close() } catch (_: Exception) {}
        }

        private fun readRequest(): Request? {
            val headers = HashMap<String, String>()
            var first = inp.readLine() ?: return null
            var line: String
            while (true) {
                line = inp.readLine() ?: return null
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] =
                        line.substring(idx + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength > 0) {
                val body = ByteArray(contentLength)
                inp.read(body)
            }
            return Request(first, headers)
        }

        private fun send(s: String) {
            out.write(s.toByteArray())
            out.flush()
        }
    }

    data class Request(val lines: String, val headers: Map<String, String>)
}
