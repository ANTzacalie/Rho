package com.mca.rho

import java.io.IOException
import java.security.SecureRandom
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal fun ByteArray.hex(): String = joinToString("") { "%02X".format(it.toInt() and 0xff) }
internal fun String.hexBytes(): ByteArray {
    require(length % 2 == 0)
    return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

internal data class Tlv(val tag: Int, val value: ByteArray, val children: List<Tlv> = emptyList()) {
    fun all(tag: Int): List<ByteArray> = (if (this.tag == tag) listOf(value) else emptyList()) + children.flatMap { it.all(tag) }
}

/** Strict, bounded BER-TLV parsing: reject truncated lengths rather than reading outside the response. */
internal object BerTlv {
    fun parse(bytes: ByteArray, depth: Int = 0): List<Tlv> {
        require(depth <= 12 && bytes.size <= 65536) { "Invalid card response" }
        val result = mutableListOf<Tlv>()
        var offset = 0
        while (offset < bytes.size) {
            val first = bytes[offset++].toInt() and 0xff
            if (first == 0 || first == 0xff) continue
            var tag = first
            if (first and 0x1f == 0x1f) {
                var count = 0
                do {
                    require(offset < bytes.size && ++count <= 3)
                    val next = bytes[offset++].toInt() and 0xff
                    tag = (tag shl 8) or next
                } while (next and 0x80 != 0)
            }
            require(offset < bytes.size)
            var size = bytes[offset++].toInt() and 0xff
            if (size and 0x80 != 0) {
                val count = size and 0x7f
                require(count in 1..2 && offset + count <= bytes.size)
                size = 0
                repeat(count) { size = (size shl 8) or (bytes[offset++].toInt() and 0xff) }
            }
            require(offset + size <= bytes.size)
            val value = bytes.copyOfRange(offset, offset + size)
            offset += size
            result += Tlv(tag, value, if (first and 0x20 != 0) parse(value, depth + 1) else emptyList())
        }
        return result
    }

    fun all(bytes: ByteArray, tag: Int): List<ByteArray> = parse(bytes).flatMap { it.all(tag) }
}

/** Read-only EMV discovery. No VERIFY, GENERATE AC, PIN, or payment authorization commands. */
internal class EmvReader(private val transceive: (ByteArray) -> ByteArray) {
    private var exchanges = 0
    private val started = System.nanoTime()
    private fun exchange(apdu: ByteArray): ByteArray {
        if (++exchanges > 128 || System.nanoTime() - started > 20_000_000_000L) {
            throw IOException("The scan took too long. Remove the card and try again.")
        }
        return transceive(apdu)
    }

    private fun command(apdu: ByteArray): ByteArray? {
        var response = exchange(apdu)
        if (response.size < 2) return null
        if (response[response.size - 2] == 0x6c.toByte()) {
            response = exchange(apdu.copyOf().apply { this[lastIndex] = response.last() })
        }
        // GET RESPONSE is bounded even if a broken card keeps returning 61xx.
        var data = byteArrayOf()
        repeat(4) {
            if (response.size < 2) return null
            val sw1 = response[response.size - 2].toInt() and 0xff
            data += response.copyOf(response.size - 2)
            if (sw1 == 0x90 && response.last() == 0.toByte()) return data
            if (sw1 != 0x61) return null
            response = exchange(byteArrayOf(0, 0xc0.toByte(), 0, 0, response.last()))
        }
        return null
    }

    private fun select(aid: ByteArray): ByteArray? = command(byteArrayOf(0, 0xa4.toByte(), 4, 0, aid.size.toByte()) + aid + byteArrayOf(0))

    fun read(): CardScan {
        val directory = select("2PAY.SYS.DDF01".toByteArray(Charsets.US_ASCII))
        val aids = directory?.let { BerTlv.all(it, 0x4f) }.orEmpty().filter { it.size in 5..16 }
            .ifEmpty { listOf("A0000000031010", "A0000000041010", "A00000002501", "A0000001523010", "A0000000651010").map { it.hexBytes() } }
        for (aid in aids.distinctBy { it.hex() }.take(12)) {
            val fci = select(aid) ?: continue
            val responses = mutableListOf(fci)
            val pdol = BerTlv.all(fci, 0x9f38).firstOrNull() ?: byteArrayOf()
            val terminalData = pdolData(pdol)
            val template = byteArrayOf(0x83.toByte()) + berLength(terminalData.size) + terminalData
            if (template.size > 255) continue
            val gpo = command(byteArrayOf(0x80.toByte(), 0xa8.toByte(), 0, 0, template.size.toByte()) + template + byteArrayOf(0))
            if (gpo != null) {
                responses += gpo
                val afl = BerTlv.all(gpo, 0x94).firstOrNull()
                    ?: BerTlv.all(gpo, 0x80).firstOrNull()?.let { if (it.size >= 2) it.copyOfRange(2, it.size) else null }
                var records = 0
                for ((sfi, first, last) in recordRanges(afl ?: byteArrayOf())) {
                    for (record in first..last) {
                        if (++records > 64) break
                        command(byteArrayOf(0, 0xb2.toByte(), record.toByte(), ((sfi shl 3) or 4).toByte(), 0))?.let { responses += it }
                    }
                    if (records >= 64) break
                }
            }
            val scan = extract(responses)
            if (scan.number.isNotEmpty()) return scan
        }
        throw IOException("This card did not share a readable card number. Try the camera or enter it manually.")
    }

    companion object {
        internal fun berLength(size: Int): ByteArray = if (size < 128) byteArrayOf(size.toByte()) else byteArrayOf(0x81.toByte(), size.toByte())

        internal fun recordRanges(afl: ByteArray): List<Triple<Int, Int, Int>> {
            require(afl.size % 4 == 0) { "Invalid card record list" }
            return afl.toList().chunked(4).map {
                val sfiByte = it[0].toInt() and 0xff
                val first = it[1].toInt() and 0xff
                val last = it[2].toInt() and 0xff
                require(sfiByte and 7 == 0 && (sfiByte shr 3) in 1..30 && first in 1..last && last <= 255)
                Triple(sfiByte shr 3, first, last)
            }
        }

        internal fun pdolData(pdol: ByteArray): ByteArray {
            var offset = 0
            var result = byteArrayOf()
            while (offset < pdol.size) {
                var tag = pdol[offset++].toInt() and 0xff
                if (tag and 0x1f == 0x1f) {
                    require(offset < pdol.size)
                    tag = (tag shl 8) or (pdol[offset++].toInt() and 0xff)
                }
                require(offset < pdol.size)
                val size = pdol[offset++].toInt() and 0xff
                require(result.size + size <= 240)
                val value = when (tag) {
                    0x9f66 -> "26000000".hexBytes() // online-capable contactless reader, no payment requested
                    0x9a -> LocalDate.now().format(DateTimeFormatter.ofPattern("yyMMdd")).hexBytes()
                    0x9f37 -> ByteArray(size).also { SecureRandom().nextBytes(it) }
                    else -> byteArrayOf()
                }
                result += value.copyOf(size)
            }
            return result
        }

        internal fun extract(responses: List<ByteArray>): CardScan {
            val nodes = responses.flatMap { BerTlv.parse(it) }
            fun first(tag: Int) = nodes.flatMap { it.all(tag) }.firstOrNull()
            val track = (first(0x57) ?: first(0x9f6b))?.hex().orEmpty()
            val number = first(0x5a)?.hex()?.trimEnd('F') ?: track.substringBefore('D')
            val expiry = first(0x5f24)?.hex() ?: track.substringAfter('D', "").take(4)
            val month = expiry.drop(2).take(2).takeIf { it.toIntOrNull() in 1..12 }.orEmpty()
            val year = expiry.take(2).takeIf { it.length == 2 && it.all(Char::isDigit) }.orEmpty()
            val holder = first(0x5f20)?.toString(Charsets.ISO_8859_1)?.trim()?.replace('/', ' ').orEmpty()
            return CardScan(number.takeIf(CardValidation::validNumber).orEmpty(), month, year, holder)
        }
    }
}
