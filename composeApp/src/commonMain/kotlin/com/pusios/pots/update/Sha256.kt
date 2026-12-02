package com.pusios.pots.update

/**
 * Streaming SHA-256, in common code.
 *
 * The download is hashed as it lands on disk, so a quarter-gigabyte APK is never held in
 * memory. Platform crypto APIs are avoided on purpose: `MessageDigest` exists only on the JVM
 * and CommonCrypto only on Apple, while the manifest check has to behave identically on every
 * target. Verified against the FIPS 180-4 vectors in `Sha256Test`.
 */
internal class Sha256 {
    private val state = intArrayOf(
        0x6a09e667,
        0xbb67ae85.toInt(),
        0x3c6ef372,
        0xa54ff53a.toInt(),
        0x510e527f,
        0x9b05688c.toInt(),
        0x1f83d9ab,
        0x5be0cd19,
    )
    private val block = ByteArray(BLOCK_BYTES)
    private var blockLength = 0
    private var totalBytes = 0L
    private val schedule = IntArray(64)

    /** Adds the next [length] bytes of [buffer] to the digest. */
    fun update(buffer: ByteArray, offset: Int, length: Int) {
        var index = offset
        val end = offset + length
        totalBytes += length
        while (index < end) {
            val take = minOf(BLOCK_BYTES - blockLength, end - index)
            buffer.copyInto(block, blockLength, index, index + take)
            blockLength += take
            index += take
            if (blockLength == BLOCK_BYTES) {
                compress()
                blockLength = 0
            }
        }
    }

    /** Pads, finishes the digest and returns it as lowercase hex. Only meaningful once. */
    fun hexDigest(): String {
        val bitLength = totalBytes * 8
        feed(byteArrayOf(0x80.toByte()))
        val padding = ByteArray((BLOCK_BYTES + 56 - blockLength) % BLOCK_BYTES)
        if (padding.isNotEmpty()) feed(padding)
        feed(ByteArray(8) { ((bitLength ushr (8 * (7 - it))) and 0xff).toByte() })

        val hex = StringBuilder(64)
        for (word in state) {
            for (shift in HEX_SHIFTS) {
                hex.append(HEX_DIGITS[(word ushr shift) and 0xf])
            }
        }
        return hex.toString()
    }

    /** Appends padding bytes without counting them towards the message length. */
    private fun feed(bytes: ByteArray) {
        var index = 0
        while (index < bytes.size) {
            val take = minOf(BLOCK_BYTES - blockLength, bytes.size - index)
            bytes.copyInto(block, blockLength, index, index + take)
            blockLength += take
            index += take
            if (blockLength == BLOCK_BYTES) {
                compress()
                blockLength = 0
            }
        }
    }

    private fun compress() {
        for (i in 0 until 16) {
            val at = i * 4
            schedule[i] = ((block[at].toInt() and 0xff) shl 24) or
                ((block[at + 1].toInt() and 0xff) shl 16) or
                ((block[at + 2].toInt() and 0xff) shl 8) or
                (block[at + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val w15 = schedule[i - 15]
            val w2 = schedule[i - 2]
            val s0 = w15.rotateRight(7) xor w15.rotateRight(18) xor (w15 ushr 3)
            val s1 = w2.rotateRight(17) xor w2.rotateRight(19) xor (w2 ushr 10)
            schedule[i] = schedule[i - 16] + s0 + schedule[i - 7] + s1
        }

        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]

        for (i in 0 until 64) {
            val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
            val choice = (e and f) xor (e.inv() and g)
            val t1 = h + s1 + choice + ROUND_CONSTANTS[i] + schedule[i]
            val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
            val majority = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + majority

            h = g
            g = f
            f = e
            e = d + t1
            d = c
            c = b
            b = a
            a = t1 + t2
        }

        state[0] += a
        state[1] += b
        state[2] += c
        state[3] += d
        state[4] += e
        state[5] += f
        state[6] += g
        state[7] += h
    }

    private companion object {
        const val BLOCK_BYTES = 64
        const val HEX_DIGITS = "0123456789abcdef"

        val HEX_SHIFTS = intArrayOf(28, 24, 20, 16, 12, 8, 4, 0)

        val ROUND_CONSTANTS = intArrayOf(
            0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
            0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
            0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
            0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
            0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
            0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
            0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
            0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
            0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
            0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
            0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
            0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
            0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
            0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
            0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
            0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
        )
    }
}

/** Lowercase hex SHA-256 of [bytes]. */
internal fun sha256Hex(bytes: ByteArray): String = Sha256().apply { update(bytes, 0, bytes.size) }.hexDigest()
