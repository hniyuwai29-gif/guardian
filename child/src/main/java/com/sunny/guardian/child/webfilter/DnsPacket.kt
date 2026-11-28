package com.sunny.guardian.child.webfilter

import java.nio.ByteBuffer
import java.util.Locale

// The tunnel routes only the virtual resolver's IPv4 address. A/AAAA queries both use this transport.
internal class DnsPacket private constructor(
    private val source: ByteArray,
    private val destination: ByteArray,
    private val sourcePort: Int,
    val query: ByteArray,
    val domain: String,
    private val questionEnd: Int
) {
    fun errorResponse(code: Int): ByteArray = query.copyOf(questionEnd).apply {
        this[2] = (0x80 or (query[2].toInt() and 0x01)).toByte()
        this[3] = (0x80 or code).toByte()
        fill(0, fromIndex = 6, toIndex = 12)
    }

    fun response(payload: ByteArray): ByteArray {
        val size = IPV4_HEADER + UDP_HEADER + payload.size
        val packet = ByteBuffer.allocate(size)
        packet.put(0x45.toByte()).put(0.toByte()).putShort(size.toShort())
        packet.putInt(0).put(64.toByte()).put(17.toByte()).putShort(0)
        packet.put(destination).put(source)
        val bytes = packet.array()
        var sum = 0
        for (offset in 0 until IPV4_HEADER step 2) sum += bytes.u16(offset)
        while (sum > 0xffff) sum = (sum and 0xffff) + (sum ushr 16)
        packet.putShort(10, sum.inv().toShort())

        // IPv4 permits a zero UDP checksum.
        packet.putShort(53).putShort(sourcePort.toShort())
        packet.putShort((UDP_HEADER + payload.size).toShort()).putShort(0).put(payload)
        return bytes
    }

    companion object {
        const val RESOLVER = "192.0.2.2"
        const val MTU = 4096
        private const val IPV4_HEADER = 20
        private const val UDP_HEADER = 8
        private val resolverAddress = byteArrayOf(192.toByte(), 0, 2, 2)

        fun parse(packet: ByteArray, size: Int): DnsPacket? {
            if (size < IPV4_HEADER + UDP_HEADER || packet[0].toInt() ushr 4 != 4) return null
            val headerLength = (packet[0].toInt() and 0x0f) * 4
            val totalLength = packet.u16(2)
            if (headerLength < IPV4_HEADER || totalLength > size ||
                totalLength < headerLength + UDP_HEADER + 12 || packet[9] != 17.toByte() ||
                packet.u16(6) and 0x3fff != 0 || packet.u16(headerLength + 2) != 53
            ) return null
            val destination = packet.copyOfRange(16, 20)
            if (!destination.contentEquals(resolverAddress)) return null
            if (packet.u16(headerLength + 4) != totalLength - headerLength) return null
            val query = packet.copyOfRange(headerLength + UDP_HEADER, totalLength)
            if (query[2].toInt() and 0xf8 != 0 || query.u16(4) != 1) return null

            val labels = mutableListOf<String>()
            var end = 12
            while (end < query.size) {
                val length = query[end++].toInt() and 0xff
                if (length == 0) {
                    if (end + 4 > query.size || end > 267) return null
                    return DnsPacket(
                        packet.copyOfRange(12, 16), destination, packet.u16(headerLength),
                        query, labels.joinToString(".").lowercase(Locale.ROOT), end + 4
                    )
                }
                if (length > 63 || end + length >= query.size || end + length > 266) return null
                // Literal dots in a wire label must never be treated as label separators.
                labels.add(query.copyOfRange(end, end + length).decodeToString().replace('.', '\u0001'))
                end += length
            }
            return null
        }

        private fun ByteArray.u16(offset: Int): Int =
            ((this[offset].toInt() and 0xff) shl 8) or (this[offset + 1].toInt() and 0xff)
    }
}
