// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.chd

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.zip.Deflater

/**
 * MatePad fork: writes a CHD v5 image of a DVD ISO (PS2 DVD games), so a game takes less space on
 * the tablet. Pure JVM, no native code: hunks are deflate-compressed ("zlib" codec, raw deflate as
 * libchdr expects), identical hunks (the zero padding most discs have) are stored once, and the map
 * is written in the compressed v5 form that libchdr reads.
 *
 * Format notes (mirrors libchdr's reader, 3rdparty/libchdr/src/libchdr_chd.c):
 *  - header: 124 bytes, big-endian, "MComprHD", version 5, compressors[0] = 'zlib';
 *  - unitbytes 2048 (one DVD sector), hunkbytes [HUNK_BYTES];
 *  - hunk data follows the header, in hunk order; COMPRESSION_SELF hunks store nothing;
 *  - map at the end: a 16-byte map header, then a bitstream: a 16-symbol huffman tree written in
 *    the RLE form (every symbol 4 bits long, so each type is simply written as 4 bits), one type per
 *    hunk, then per hunk the length/crc or the self reference;
 *  - no metadata (DVDs need none; PCSX2 takes the sector size from unitbytes).
 *
 * CD images (BIN/CUE, 2352-byte sectors) are not handled here: almost every PS2 game is a DVD,
 * and CDs need track metadata and the cdzl codec.
 */
class ChdWriter(
    private val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8),
) {
    companion object {
        const val UNIT_BYTES = 2048
        const val HUNK_BYTES = UNIT_BYTES * 8 // 16 KiB
        private const val HEADER_SIZE = 124
        private const val TYPE_ZLIB = 0
        private const val TYPE_NONE = 4
        private const val TYPE_SELF = 5
        private val CODEC_ZLIB = tag('z', 'l', 'i', 'b')

        private fun tag(a: Char, b: Char, c: Char, d: Char) =
            (a.code shl 24) or (b.code shl 16) or (c.code shl 8) or d.code

        private val CRC16_TABLE = IntArray(256).also { t ->
            for (i in 0 until 256) {
                var crc = i shl 8
                repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
                t[i] = crc and 0xFFFF
            }
        }

        /** CRC-16/CCITT-FALSE, the crc16 libchdr checks hunks and the map with. */
        fun crc16(data: ByteArray, off: Int = 0, len: Int = data.size): Int {
            var crc = 0xFFFF
            for (i in off until off + len) {
                crc = ((crc shl 8) xor CRC16_TABLE[((crc ushr 8) xor (data[i].toInt() and 0xFF)) and 0xFF]) and 0xFFFF
            }
            return crc
        }

        private fun bitsFor(v: Long): Int {
            var bits = 0
            while (bits < 63 && (1L shl bits) <= v) bits++
            return bits
        }
    }

    /** Called with (bytes read so far, total); return false to cancel. */
    fun interface Progress { fun onProgress(done: Long, total: Long): Boolean }

    class Result(val inputBytes: Long, val outputBytes: Long)

    private class Hunk(val type: Int, val data: ByteArray?, val crc: Int, val hash: ByteArray)

    /**
     * Convert [input] ([length] bytes, a multiple of 2048) into a CHD written to [out] from position
     * 0. Throws on error or cancellation; the caller deletes the partial file.
     */
    fun write(input: InputStream, length: Long, out: FileChannel, progress: Progress? = null): Result {
        require(length > 0 && length % UNIT_BYTES == 0L) { "not a DVD image (size is not a multiple of 2048)" }
        val hunkCount = ((length + HUNK_BYTES - 1) / HUNK_BYTES).toInt()
        val types = ByteArray(hunkCount)
        val lengths = IntArray(hunkCount)
        val crcs = IntArray(hunkCount)
        val selfRefs = IntArray(hunkCount)
        val seen = HashMap<String, Int>()
        val rawSha1 = MessageDigest.getInstance("SHA-1")

        out.truncate(0)
        out.position(HEADER_SIZE.toLong())
        val firstOffset = HEADER_SIZE.toLong()

        val pool = Executors.newFixedThreadPool(threads)
        try {
            var read = 0L
            var hunkIndex = 0
            val batchSize = threads * 4
            while (hunkIndex < hunkCount) {
                // Read a batch in order, compress it in parallel, then write it in order.
                val raw = ArrayList<ByteArray>(batchSize)
                while (raw.size < batchSize && hunkIndex + raw.size < hunkCount) {
                    val buf = ByteArray(HUNK_BYTES)
                    val want = minOf(HUNK_BYTES.toLong(), length - read).toInt()
                    var got = 0
                    while (got < want) {
                        val n = input.read(buf, got, want - got)
                        if (n < 0) throw java.io.EOFException("image ended early")
                        got += n
                    }
                    rawSha1.update(buf, 0, want)
                    read += want
                    raw.add(buf) // the tail of the last hunk stays zero, as chdman pads it
                }
                val futures: List<Future<Hunk>> = raw.map { buf -> pool.submit(Callable { compress(buf) }) }
                for (f in futures) {
                    val h = f.get()
                    val key = h.hash.joinToString("") { "%02x".format(it) }
                    val prior = seen[key]
                    if (prior != null) {
                        types[hunkIndex] = TYPE_SELF.toByte()
                        selfRefs[hunkIndex] = prior
                    } else {
                        seen[key] = hunkIndex
                        types[hunkIndex] = h.type.toByte()
                        crcs[hunkIndex] = h.crc
                        lengths[hunkIndex] = h.data!!.size
                        writeFully(out, ByteBuffer.wrap(h.data))
                    }
                    hunkIndex++
                }
                if (progress != null && !progress.onProgress(read, length)) throw InterruptedException("cancelled")
            }
        } finally {
            pool.shutdownNow()
        }

        // ---- map ---------------------------------------------------------------------------
        val mapOffset = out.position()
        val maxLen = lengths.maxOrNull() ?: 0
        val maxSelf = selfRefs.maxOrNull() ?: 0
        val lengthBits = maxOf(1, bitsFor(maxLen.toLong()))
        val selfBits = maxOf(1, bitsFor(maxSelf.toLong()))
        val bits = BitWriter()
        // Huffman tree, RLE form, 4 bits per entry (decoder maxbits 8): every one of the 16 symbols
        // is 4 bits long, so the canonical code of symbol n is n itself.
        repeat(16) { bits.write(4, 4) }
        for (i in 0 until hunkCount) bits.write(types[i].toInt(), 4)
        val rawMap = ByteArray(hunkCount * 12)
        var cur = firstOffset
        for (i in 0 until hunkCount) {
            val t = types[i].toInt()
            var len = 0
            var offset = cur
            var crc = 0
            when (t) {
                TYPE_ZLIB -> { len = lengths[i]; crc = crcs[i]; bits.write(len, lengthBits); bits.write(crc, 16); cur += len }
                TYPE_NONE -> { len = HUNK_BYTES; crc = crcs[i]; bits.write(crc, 16); cur += len }
                TYPE_SELF -> { offset = selfRefs[i].toLong(); bits.write(selfRefs[i], selfBits) }
            }
            val p = i * 12
            rawMap[p] = t.toByte()
            rawMap[p + 1] = (len ushr 16).toByte(); rawMap[p + 2] = (len ushr 8).toByte(); rawMap[p + 3] = len.toByte()
            for (b in 0 until 6) rawMap[p + 4 + b] = (offset ushr (40 - 8 * b)).toByte()
            rawMap[p + 10] = (crc ushr 8).toByte(); rawMap[p + 11] = crc.toByte()
        }
        val mapBits = bits.toByteArray()
        val mapHeader = ByteBuffer.allocate(16)
        mapHeader.putInt(mapBits.size)
        putUInt48(mapHeader, firstOffset)
        mapHeader.putShort(crc16(rawMap).toShort())
        mapHeader.put(lengthBits.toByte()).put(selfBits.toByte()).put(0).put(0)
        mapHeader.flip()
        writeFully(out, mapHeader)
        writeFully(out, ByteBuffer.wrap(mapBits))
        // libchdr wants the map to end before the file does; a few bytes of slack keep it so.
        writeFully(out, ByteBuffer.wrap(ByteArray(16)))
        val total = out.position()

        // ---- header ------------------------------------------------------------------------
        val raw = rawSha1.digest()
        val overall = MessageDigest.getInstance("SHA-1").digest(raw) // no metadata to fold in
        val header = ByteBuffer.allocate(HEADER_SIZE)
        header.put("MComprHD".toByteArray(Charsets.US_ASCII))
        header.putInt(HEADER_SIZE).putInt(5)
        header.putInt(CODEC_ZLIB).putInt(0).putInt(0).putInt(0)
        header.putLong(length)
        header.putLong(mapOffset)
        header.putLong(0) // metaoffset: none
        header.putInt(HUNK_BYTES).putInt(UNIT_BYTES)
        header.put(raw).put(overall).put(ByteArray(20))
        header.flip()
        out.position(0)
        writeFully(out, header)
        out.force(true)
        return Result(length, total)
    }

    private fun compress(buf: ByteArray): Hunk {
        val hash = MessageDigest.getInstance("SHA-1").digest(buf)
        val crc = crc16(buf)
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            d.setInput(buf)
            d.finish()
            val outBuf = ByteArray(HUNK_BYTES)
            var n = 0
            while (!d.finished() && n < outBuf.size) n += d.deflate(outBuf, n, outBuf.size - n)
            // Not worth it (or did not fit): store the hunk as is.
            if (!d.finished() || n >= HUNK_BYTES) return Hunk(TYPE_NONE, buf, crc, hash)
            return Hunk(TYPE_ZLIB, outBuf.copyOf(n), crc, hash)
        } finally {
            d.end()
        }
    }

    private fun putUInt48(b: ByteBuffer, v: Long) {
        for (i in 0 until 6) b.put((v ushr (40 - 8 * i)).toByte())
    }

    private fun writeFully(ch: FileChannel, b: ByteBuffer) {
        while (b.hasRemaining()) ch.write(b)
    }

    /** MSB-first bit writer, the order libchdr's bitstream reads in. */
    private class BitWriter {
        private val out = java.io.ByteArrayOutputStream()
        private var acc = 0L
        private var n = 0
        fun write(value: Int, bits: Int) {
            if (bits == 0) return
            acc = (acc shl bits) or (value.toLong() and ((1L shl bits) - 1))
            n += bits
            while (n >= 8) {
                out.write(((acc ushr (n - 8)) and 0xFF).toInt())
                n -= 8
            }
            acc = acc and ((1L shl n) - 1)
        }
        fun toByteArray(): ByteArray {
            if (n > 0) { out.write(((acc shl (8 - n)) and 0xFF).toInt()); n = 0; acc = 0 }
            return out.toByteArray()
        }
    }
}
