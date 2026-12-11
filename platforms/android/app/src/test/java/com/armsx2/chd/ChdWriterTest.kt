// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.chd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.StandardOpenOption
import kotlin.random.Random

/**
 * Writes a synthetic DVD image (zero runs, random data, repeated hunks, text, an odd tail) to a CHD.
 * The output is left in build/chdtest so an external reader (tools/verify_chd.py) can check it
 * against the ISO byte for byte.
 */
class ChdWriterTest {
    @Test
    fun writesReadableChd() {
        val dir = File("build/chdtest").apply { mkdirs() }
        val iso = File(dir, "test.iso")
        val rnd = Random(1234)
        val sectors = 2048 * 3 + 5 // not a whole number of hunks
        RandomAccessFile(iso, "rw").use { f ->
            f.setLength(0)
            val repeated = ByteArray(ChdWriter.HUNK_BYTES).also { rnd.nextBytes(it) }
            for (s in 0 until sectors) {
                val sector = ByteArray(2048)
                when ((s / 8) % 5) {
                    0 -> {} // zeros
                    1 -> rnd.nextBytes(sector) // incompressible
                    2 -> System.arraycopy(repeated, (s % 8) * 2048, sector, 0, 2048) // duplicate hunk
                    3 -> "PS2 GAME TEXT sector $s ".toByteArray().let { t -> for (i in sector.indices) sector[i] = t[i % t.size] }
                    4 -> for (i in sector.indices) sector[i] = (i * s).toByte()
                }
                f.write(sector)
            }
        }
        val chd = File(dir, "test.chd")
        val result = java.nio.channels.FileChannel.open(
            chd.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.READ,
            StandardOpenOption.TRUNCATE_EXISTING,
        ).use { ch -> iso.inputStream().buffered().use { ChdWriter(threads = 4).write(it, iso.length(), ch) } }
        assertEquals(iso.length(), result.inputBytes)
        assertTrue("compressed", result.outputBytes < result.inputBytes)
        assertEquals(result.outputBytes, chd.length())
    }

    @Test
    fun crc16MatchesLibchdr() {
        // CRC-16/CCITT-FALSE check value.
        assertEquals(0x29B1, ChdWriter.crc16("123456789".toByteArray()))
    }
}
