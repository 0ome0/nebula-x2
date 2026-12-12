// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.chd

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Inflater

/**
 * Nebula X2: checks a CHD before a game boots from it, and right after the converter writes one.
 *
 * A CHD keeps its map (where each piece of the disc is) at the very END of the file, so a copy that
 * stopped early, or a file still being copied, opens with "decompression error" and nothing else to
 * go on. [quick] tells that apart in a few bytes: the size the file should have against the size it
 * has. [full] goes further for CHDs this app wrote (zlib hunks, the plain map tree): it unpacks every
 * hunk and checks its CRC, the way the emulator will read it.
 */
object ChdCheck {
    sealed interface Result {
        data object Ok : Result
        /** Shorter than its own header says: a copy that did not finish. */
        data class Incomplete(val have: Long, val want: Long) : Result
        /** The map at the end is blank or does not add up. */
        data object BrokenMap : Result
        data class BadHunk(val index: Int) : Result
        data object NotChd : Result
    }

    private fun u48(b: ByteBuffer, at: Int): Long {
        var v = 0L
        for (i in 0 until 6) v = (v shl 8) or (b.get(at + i).toLong() and 0xFF)
        return v
    }

    private fun readAt(ch: FileChannel, pos: Long, n: Int): ByteBuffer? {
        val b = ByteBuffer.allocate(n)
        var p = pos
        while (b.hasRemaining()) {
            val r = ch.read(b, p)
            if (r < 0) return null
            p += r
        }
        b.flip()
        return b
    }

    private class Header(val logical: Long, val mapOffset: Long, val hunkBytes: Int, val codec0: Int)

    private fun header(ch: FileChannel): Header? {
        val h = readAt(ch, 0, 124) ?: return null
        val tag = ByteArray(8).also { h.get(0, it) }
        if (String(tag, Charsets.US_ASCII) != "MComprHD" || h.getInt(12) != 5) return null
        return Header(h.getLong(32), h.getLong(40), h.getInt(56), h.getInt(16))
    }

    /** Size and map sanity only: a few reads, fine on the launch path. */
    fun quick(ch: FileChannel): Result {
        val size = ch.size()
        val h = header(ch) ?: return Result.NotChd
        if (h.codec0 == 0) return Result.Ok // uncompressed CHD: no map to check
        val mh = readAt(ch, h.mapOffset, 16) ?: return Result.Incomplete(size, h.mapOffset + 16)
        val mapBytes = mh.getInt(0).toLong() and 0xFFFFFFFFL
        val want = h.mapOffset + 16 + mapBytes
        if (size <= want) return Result.Incomplete(size, want + 1)
        val firstOffset = u48(mh, 4)
        if (mapBytes == 0L || firstOffset == 0L || firstOffset >= h.mapOffset) return Result.BrokenMap
        return Result.Ok
    }

    /** A short fingerprint of a file's first and last megabyte and its exact size, to compare a
     *  copy against its original on another device. */
    fun fingerprint(ch: FileChannel): String {
        val size = ch.size()
        val crc = java.util.zip.CRC32()
        val n = minOf(size, 1L shl 20).toInt()
        readAt(ch, 0, n)?.let { crc.update(it) }
        readAt(ch, size - n, n)?.let { crc.update(it) }
        return "%08X · %,d bytes".format(crc.value, size)
    }

    /** Every hunk, for CHDs in the form ChdWriter writes. Others get [quick] only. */
    fun full(ch: FileChannel, progress: ((Float) -> Boolean)? = null): Result {
        val q = quick(ch)
        if (q != Result.Ok) return q
        val h = header(ch)!!
        val mh = readAt(ch, h.mapOffset, 16)!!
        val mapBytes = mh.getInt(0)
        val firstOffset = u48(mh, 4)
        val mapCrc = mh.getShort(10).toInt() and 0xFFFF
        val lengthBits = mh.get(12).toInt()
        val selfBits = mh.get(13).toInt()
        val bits = readAt(ch, h.mapOffset + 16, mapBytes)!!.array()
        // Our tree: sixteen 4-bit entries of value 4 (0x44 x8). Anything else came from another tool.
        for (i in 0 until 8) if (bits[i] != 0x44.toByte()) return Result.Ok
        val hunks = ((h.logical + h.hunkBytes - 1) / h.hunkBytes).toInt()
        var bitPos = 64L
        fun read(n: Int): Int {
            var v = 0
            repeat(n) {
                val byte = (bitPos ushr 3).toInt()
                val bit = if (byte < bits.size) (bits[byte].toInt() ushr (7 - (bitPos and 7).toInt())) and 1 else 0
                v = (v shl 1) or bit
                bitPos++
            }
            return v
        }
        val types = IntArray(hunks) { read(4) }
        val raw = ByteArray(hunks * 12)
        val offs = LongArray(hunks)
        val lens = IntArray(hunks)
        val crcs = IntArray(hunks)
        var cur = firstOffset
        for (i in 0 until hunks) {
            when (types[i]) {
                0 -> { lens[i] = read(lengthBits); crcs[i] = read(16); offs[i] = cur; cur += lens[i] }
                4 -> { lens[i] = h.hunkBytes; crcs[i] = read(16); offs[i] = cur; cur += lens[i] }
                5 -> offs[i] = read(selfBits).toLong()
                else -> return Result.BrokenMap
            }
            val p = i * 12
            raw[p] = types[i].toByte()
            raw[p + 1] = (lens[i] ushr 16).toByte(); raw[p + 2] = (lens[i] ushr 8).toByte(); raw[p + 3] = lens[i].toByte()
            for (b in 0 until 6) raw[p + 4 + b] = (offs[i] ushr (40 - 8 * b)).toByte()
            raw[p + 10] = (crcs[i] ushr 8).toByte(); raw[p + 11] = crcs[i].toByte()
        }
        if (ChdWriter.crc16(raw) != mapCrc) return Result.BrokenMap
        val out = ByteArray(h.hunkBytes)
        val inf = Inflater(true)
        try {
            for (i in 0 until hunks) {
                if (types[i] == 5) continue
                val data = readAt(ch, offs[i], lens[i])?.array() ?: return Result.BadHunk(i)
                val plain = if (types[i] == 4) data else {
                    inf.reset()
                    inf.setInput(data)
                    val n = runCatching { inf.inflate(out) }.getOrDefault(-1)
                    if (n != h.hunkBytes) return Result.BadHunk(i)
                    out
                }
                if (ChdWriter.crc16(plain) != crcs[i]) return Result.BadHunk(i)
                if (progress != null && i % 256 == 0 && !progress(i.toFloat() / hunks)) return Result.Ok
            }
        } finally {
            inf.end()
        }
        return Result.Ok
    }
}
