package com.pusios.pots.devicecontrol

import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket

/**
 * DNS-SD advertisement of the agent as `_pots-agent._tcp.local` over mDNS, with the announcement
 * in TXT records (no secrets: `cid`, `did`, `fp`, `os`, `name`, `privilege`, `agent`, `proto`).
 *
 * mDNS only advertises; it is never trusted. The controller still opens a pinned mTLS connection
 * and the agent still refuses foreign client certificates, so a spoofed advertisement cannot get
 * anyone closer than a failed TLS handshake. The codec is separated from the socket so the wire
 * format is tested without a multicast-capable network.
 */
object MdnsCodec {
    const val TYPE_A = 1
    const val TYPE_PTR = 12
    const val TYPE_TXT = 16
    const val TYPE_SRV = 33
    const val CLASS_IN = 1

    private const val MAX_POINTER_JUMPS = 16

    fun encodeQuery(
        serviceType: String = DeviceControlProtocol.SERVICE_TYPE,
        transactionId: Int = 0,
    ): ByteArray {
        val out = ArrayList<Byte>(128)
        writeU16(out, transactionId)
        writeU16(out, 0) // flags: standard query
        writeU16(out, 1) // questions
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, 0)
        writeName(out, serviceType)
        writeU16(out, TYPE_PTR)
        writeU16(out, CLASS_IN)
        return out.toByteArray()
    }

    /**
     * Builds one response answering "who offers this service": PTR to the instance, SRV with the
     * port and host name, TXT with the announcement, and an A record carrying the IPv4 address so
     * the controller does not need a second lookup.
     */
    fun encodeResponse(
        announcement: DeviceAnnouncement,
        port: Int,
        hostName: String,
        ipv4: ByteArray,
        serviceType: String = DeviceControlProtocol.SERVICE_TYPE,
        ttlSeconds: Int = 120,
    ): ByteArray {
        require(ipv4.size == 4) { "A record needs an IPv4 address" }
        val instance = "${announcement.did}.$serviceType"
        val out = ArrayList<Byte>(512)
        writeU16(out, 0)
        writeU16(out, 0x8400) // response + authoritative
        writeU16(out, 0) // questions
        writeU16(out, 4) // answers: PTR, SRV, TXT, A
        writeU16(out, 0)
        writeU16(out, 0)
        // PTR serviceType -> instance
        writeName(out, serviceType)
        writeU16(out, TYPE_PTR)
        writeU16(out, CLASS_IN)
        writeU32(out, ttlSeconds)
        val ptrData = ArrayList<Byte>()
        writeName(ptrData, instance)
        writeRecordData(out, ptrData)
        // SRV instance -> hostName:port
        writeName(out, instance)
        writeU16(out, TYPE_SRV)
        writeU16(out, CLASS_IN)
        writeU32(out, ttlSeconds)
        val srvData = ArrayList<Byte>()
        writeU16(srvData, 0)
        writeU16(srvData, 0)
        writeU16(srvData, port)
        writeName(srvData, hostName)
        writeRecordData(out, srvData)
        // TXT announcement
        writeName(out, instance)
        writeU16(out, TYPE_TXT)
        writeU16(out, CLASS_IN)
        writeU32(out, ttlSeconds)
        val txtData = ArrayList<Byte>()
        for ((key, value) in announcement.toTxt()) {
            val entry = "$key=$value".encodeToByteArray()
            check(entry.size <= 255) { "TXT entry too long: $key" }
            txtData.add((entry.size and 0xFF).toByte())
            txtData.addAll(entry.toList())
        }
        writeRecordData(out, txtData)
        // A hostName -> ipv4
        writeName(out, hostName)
        writeU16(out, TYPE_A)
        writeU16(out, CLASS_IN)
        writeU32(out, ttlSeconds)
        writeU16(out, 4)
        out.addAll(ipv4.toList())
        return out.toByteArray()
    }

    /** Services found in one response packet, with `host` already resolved to an IPv4 address. */
    fun parseServices(bytes: ByteArray): List<MdnsService> {
        val records = parseRecords(bytes)
        val instances = records.filter { it.type == TYPE_PTR }.mapNotNull { it.targetName }
        val srv = records.filter { it.type == TYPE_SRV }.associateBy { it.owner }
        val txt = records.filter { it.type == TYPE_TXT }.associateBy { it.owner }
        val addresses = records.filter { it.type == TYPE_A }.associate { it.owner to it.ipv4 }
        return instances.mapNotNull { instance ->
            val service = srv[instance] ?: return@mapNotNull null
            val txtMap = txt[instance]?.txt ?: return@mapNotNull null
            val announcement = DeviceAnnouncement.fromTxt(txtMap) ?: return@mapNotNull null
            val host = service.targetName?.let { addresses[it] } ?: return@mapNotNull null
            MdnsService(host = host, port = service.port ?: return@mapNotNull null, announcement = announcement)
        }
    }

    /** True when the packet is a query for [serviceType]. */
    fun isQueryFor(
        bytes: ByteArray,
        serviceType: String = DeviceControlProtocol.SERVICE_TYPE,
    ): Boolean {
        if (bytes.size < 12) return false
        val flags = readU16(bytes, 2)
        if (flags and 0x8000 != 0) return false // a response
        val questions = readU16(bytes, 4)
        var offset = 12
        repeat(questions) {
            val (name, next) = readName(bytes, offset) ?: return false
            offset = next
            if (offset + 4 > bytes.size) return false
            val type = readU16(bytes, offset)
            offset += 4
            if (name.equals(serviceType, ignoreCase = true) && type == TYPE_PTR) return true
        }
        return false
    }

    internal data class Record(
        val owner: String,
        val type: Int,
        val targetName: String? = null,
        val port: Int? = null,
        val txt: Map<String, String>? = null,
        val ipv4: String? = null,
    )

    internal fun parseRecords(bytes: ByteArray): List<Record> {
        if (bytes.size < 12) return emptyList()
        val questions = readU16(bytes, 4)
        val answers = readU16(bytes, 6) + readU16(bytes, 8) + readU16(bytes, 10)
        var offset = 12
        repeat(questions) {
            val (_, next) = readName(bytes, offset) ?: return emptyList()
            offset = next + 4
            if (offset > bytes.size) return emptyList()
        }
        val records = ArrayList<Record>(answers)
        repeat(answers) {
            val (owner, afterName) = readName(bytes, offset) ?: return records
            if (afterName + 10 > bytes.size) return records
            val type = readU16(bytes, afterName)
            val length = readU16(bytes, afterName + 8)
            val dataStart = afterName + 10
            if (dataStart + length > bytes.size) return records
            offset = dataStart + length
            records += when (type) {
                TYPE_PTR -> {
                    val (target, _) = readName(bytes, dataStart) ?: return records
                    Record(owner, type, targetName = target)
                }

                TYPE_SRV -> {
                    if (length < 7) return records
                    val port = readU16(bytes, dataStart + 4)
                    val (target, _) = readName(bytes, dataStart + 6) ?: return records
                    Record(owner, type, targetName = target, port = port)
                }

                TYPE_TXT -> {
                    val map = HashMap<String, String>()
                    var cursor = dataStart
                    while (cursor < dataStart + length) {
                        val len = bytes[cursor].toInt() and 0xFF
                        cursor += 1
                        if (cursor + len > dataStart + length) break
                        val entry = bytes.copyOfRange(cursor, cursor + len).decodeToString()
                        cursor += len
                        val eq = entry.indexOf('=')
                        if (eq > 0) map[entry.substring(0, eq)] = entry.substring(eq + 1)
                    }
                    Record(owner, type, txt = map)
                }

                TYPE_A -> {
                    if (length != 4) return records
                    val ip = (0..3).joinToString(".") { (bytes[dataStart + it].toInt() and 0xFF).toString() }
                    Record(owner, type, ipv4 = ip)
                }

                else -> Record(owner, type)
            }
        }
        return records
    }

    private fun writeU16(out: MutableList<Byte>, value: Int) {
        out.add(((value ushr 8) and 0xFF).toByte())
        out.add((value and 0xFF).toByte())
    }

    private fun writeU32(out: MutableList<Byte>, value: Int) {
        out.add(((value ushr 24) and 0xFF).toByte())
        out.add(((value ushr 16) and 0xFF).toByte())
        out.add(((value ushr 8) and 0xFF).toByte())
        out.add((value and 0xFF).toByte())
    }

    private fun writeRecordData(out: MutableList<Byte>, data: List<Byte>) {
        writeU16(out, data.size)
        out.addAll(data)
    }

    private fun writeName(out: MutableList<Byte>, name: String) {
        val labels = name.trimEnd('.').split('.').filter { it.isNotEmpty() }
        for (label in labels) {
            val encoded = label.encodeToByteArray()
            check(encoded.size <= 63) { "DNS label too long: $label" }
            out.add((encoded.size and 0xFF).toByte())
            out.addAll(encoded.toList())
        }
        out.add(0)
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    /** Reads a (possibly compressed) DNS name; returns the name and the offset after it in the stream. */
    private fun readName(
        bytes: ByteArray,
        start: Int,
    ): Pair<String, Int>? {
        val labels = ArrayList<String>()
        var offset = start
        var endOffset = -1
        var jumps = 0
        while (true) {
            if (offset >= bytes.size) return null
            val len = bytes[offset].toInt() and 0xFF
            if (len == 0) {
                if (endOffset < 0) endOffset = offset + 1
                break
            }
            if (len and 0xC0 == 0xC0) {
                if (offset + 1 >= bytes.size) return null
                val pointer = ((len and 0x3F) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
                if (endOffset < 0) endOffset = offset + 2
                jumps += 1
                if (jumps > MAX_POINTER_JUMPS) return null
                offset = pointer
                continue
            }
            if (offset + 1 + len > bytes.size) return null
            labels += bytes.copyOfRange(offset + 1, offset + 1 + len).decodeToString()
            offset += 1 + len
        }
        return labels.joinToString(".") to endOffset
    }
}

/** One service found over mDNS; [host] is the IPv4 address from the A record. */
data class MdnsService(
    val host: String,
    val port: Int,
    val announcement: DeviceAnnouncement,
)

/**
 * Replies to `_pots-agent._tcp.local` PTR queries with this agent's announcement. Best effort: a
 * host without multicast simply never answers, and discovery falls back to the address scan.
 */
class DeviceMdnsResponder(
    private val announcement: DeviceAnnouncement,
    private val port: Int,
    private val ipv4: ByteArray,
    private val hostName: String = "${announcement.did}.local",
    private val groupAddress: String = "224.0.0.251",
    private val groupPort: Int = 5353,
) {
    private var socket: MulticastSocket? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    fun start() {
        check(!running) { "mDNS responder already started" }
        val group = InetAddress.getByName(groupAddress)
        val created = MulticastSocket(groupPort).apply {
            reuseAddress = true
            joinGroup(InetSocketAddress(group, groupPort), null)
        }
        socket = created
        running = true
        worker =
            Thread({
                val buffer = ByteArray(2048)
                while (running) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        created.receive(packet)
                        if (!MdnsCodec.isQueryFor(packet.data.copyOf(packet.length))) continue
                        val response = MdnsCodec.encodeResponse(announcement, port, hostName, ipv4)
                        created.send(DatagramPacket(response, response.size, group, groupPort))
                    } catch (_: Exception) {
                        if (!running) break
                    }
                }
            }, "pots-agent-mdns").apply {
                isDaemon = true
                start()
            }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        worker?.join(1000)
        worker = null
    }
}

/** Sends one `_pots-agent._tcp.local` PTR query and collects answers for [timeoutMillis]. */
class DeviceMdnsQuerier(
    private val groupAddress: String = "224.0.0.251",
    private val groupPort: Int = 5353,
) {
    fun query(timeoutMillis: Long = 800): List<MdnsService> {
        val group = InetAddress.getByName(groupAddress)
        val results = LinkedHashMap<String, MdnsService>()
        val socket =
            try {
                MulticastSocket().apply {
                    reuseAddress = true
                    soTimeout = 200
                    joinGroup(InetSocketAddress(group, groupPort), null)
                }
            } catch (_: Exception) {
                return emptyList()
            }
        try {
            val query = MdnsCodec.encodeQuery(transactionId = 0)
            socket.send(DatagramPacket(query, query.size, group, groupPort))
            val deadline = System.nanoTime() + timeoutMillis * 1_000_000
            val buffer = ByteArray(2048)
            while (System.nanoTime() < deadline) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    for (service in MdnsCodec.parseServices(packet.data.copyOf(packet.length))) {
                        results[service.announcement.did] = service
                    }
                } catch (_: java.net.SocketTimeoutException) {
                    // keep listening until the deadline
                } catch (_: Exception) {
                    break
                }
            }
        } catch (_: Exception) {
            // no multicast route: the caller falls back to the address scan
        } finally {
            runCatching { socket.close() }
        }
        return results.values.toList()
    }
}
