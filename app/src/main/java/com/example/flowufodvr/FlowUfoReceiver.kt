package com.example.flowufodvr

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference

class FlowUfoReceiver(
    private val droneIp: String = "192.168.169.1",
    private val dronePort: Int = 8800,
    private val onFrame: (ByteArray) -> Unit
) {
    private val frameRef = AtomicReference<ByteArray>(ByteArray(0))
    @Volatile private var running = true
    private var socket: DatagramSocket? = null

    // Daftar baris log yang ditampilkan di layar
    val debugLines: List<String> get() = logLines.toList()
    private val logLines = java.util.Collections.synchronizedList(ArrayList<String>())

    private fun addLog(line: String) {
        if (logLines.size > 15) logLines.removeAt(0)
        logLines.add(line)
    }

    fun latestFrame(): ByteArray = frameRef.get()

    fun start() {
        Thread {
            try {
                socket = DatagramSocket().apply { soTimeout = 50 }
                val drone = InetAddress.getByName(droneIp)
                val s = socket ?: return@Thread
                val buf = ByteArray(2048)
                val pkt = DatagramPacket(buf, buf.size)

                var lastProbe = 0L
                var lastAck = 0L
                var lastFrag = 0L
                var nextSeq = 1L

                data class Slot(
                    var seq: Long = -1,
                    val frags: HashMap<Int, ByteArray> = HashMap(),
                    var total: Int = 0,
                    var w: Int = 0,
                    var h: Int = 0,
                    var q: Int = 50,
                    var done: Boolean = false,
                    var sent: Boolean = false
                )
                var slots = Array(4) { Slot() }

                val probe = byteArrayOf(0xEF.toByte(), 0x00, 0x04, 0x00)

                while (running) {
                    val now = System.currentTimeMillis()

                    if (now - lastProbe >= 100) {
                        s.send(DatagramPacket(probe, probe.size, drone, dronePort))
                        lastProbe = now
                    }

                    try {
                        pkt.length = buf.size
                        s.receive(pkt)
                        val len = pkt.length
                        if (len >= 0x38 && buf[0] == 0x93.toByte() && buf[1] == 0x01.toByte()) {
                            lastFrag = now
                            val bb = ByteBuffer.wrap(buf, 0, len).order(ByteOrder.LITTLE_ENDIAN)
                            val seq = bb.getLong(8)
                            val fragIdx = bb.getInt(0x20)
                            val fragTot = bb.getInt(0x24)
                            val bodyLen = bb.getInt(0x28)
                            val w = bb.getShort(0x2C).toInt() and 0xFFFF
                            val h = bb.getShort(0x2E).toInt() and 0xFFFF
                            val q = buf[0x30].toInt() and 0xFF
                            val exp = if (fragIdx == fragTot - 1) bodyLen and 0x3FF else 1024
                            val end = minOf(0x38 + exp, len)
                            val payload = buf.copyOfRange(0x38, end)

                            val idx = ((seq - 1) and 3).toInt()
                            if (slots[idx].seq != seq) {
                                if (slots[idx].seq != -1L && slots[idx].seq != seq - 4) {
                                    continue
                                }
                                slots[idx] = Slot(seq = seq, total = fragTot, w = w, h = h, q = q)
                                addLog("NEW seq=$seq tot=$fragTot len=$bodyLen w=$w h=$h q=$q")
                            }
                            slots[idx].frags[fragIdx] = payload
                            if (slots[idx].frags.size == slots[idx].total) {
                                slots[idx].done = true
                            }
                        }
                    } catch (_: Exception) { }

                    if (lastFrag > 0 && now - lastAck >= 25) {
                        val ack = ByteArray(2 + 0x56 + 4 * 8)
                        ack[0] = 0xEF.toByte(); ack[1] = 0x02
                        s.send(DatagramPacket(ack, ack.size, drone, dronePort))
                        lastAck = now
                    }

                    for (slot in slots) {
                        if (slot.done && !slot.sent && slot.seq == nextSeq) {
                            val scan = java.io.ByteArrayOutputStream()
                            var ok = true
                            for (i in 0 until slot.total) {
                                val f = slot.frags[i]
                                if (f == null) { ok = false; break }
                                scan.write(f)
                            }
                            if (ok) {
                                val scanBytes = scan.toByteArray()
                                val first16 = scanBytes.take(16).joinToString(" ") { "%02X".format(it) }
                                addLog("FRAME seq=${slot.seq} w=${slot.w} h=${slot.h} q=${slot.q} scanLen=${scanBytes.size}")
                                addLog("FIRST16 $first16")
                                val hdr = JpegHeader.build(slot.w, slot.h, slot.q)
                                val jpeg = hdr + scanBytes +
                                        byteArrayOf(0xFF.toByte(), 0xD9.toByte())
                                frameRef.set(jpeg)
                                slot.sent = true
                                nextSeq++
                                onFrame(jpeg)
                            }
                        }
                    }

                    if (lastFrag > 0 && now - lastFrag > 3000) {
                        slots = Array(4) { Slot() }
                        nextSeq = 1
                        lastFrag = 0
                    }
                }
            } catch (_: Exception) { }
        }.apply { isDaemon = true; name = "FlowUfoReceiver"; start() }
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: Exception) { }
    }
}
