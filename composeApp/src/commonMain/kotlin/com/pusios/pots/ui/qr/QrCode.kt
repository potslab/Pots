package com.pusios.pots.ui.qr

/**
 * A small, dependency-free QR Code encoder (byte mode, error correction M, versions 1–10).
 *
 * Device control shares its download link over the LAN, and the QR code of a LAN URL is short
 * (~40–190 bytes), so one fixed error-correction level and ten versions cover the whole range
 * without pulling a native QR library into the app. The output is a plain module matrix: the UI
 * draws it on a Canvas and the tests check it module for module against a reference encoder.
 */
class QrCode internal constructor(
    val version: Int,
    val mask: Int,
    private val modules: BooleanArray,
) {
    val size: Int = version * 4 + 17

    fun isDark(x: Int, y: Int): Boolean = modules[y * size + x]

    private data class VersionInfo(
        val version: Int,
        val ecPerBlock: Int,
        val group1Blocks: Int,
        val group1Data: Int,
        val group2Blocks: Int,
        val group2Data: Int,
    ) {
        val totalDataCodewords: Int get() = group1Blocks * group1Data + group2Blocks * group2Data
    }

    companion object {
        /** Medium error correction: 15% recovery, the standard choice for printed/on-screen codes. */
        private const val EC_LEVEL_M = 0b00

        private val VERSIONS = listOf(
            VersionInfo(1, 10, 1, 16, 0, 0),
            VersionInfo(2, 16, 1, 28, 0, 0),
            VersionInfo(3, 26, 1, 44, 0, 0),
            VersionInfo(4, 18, 2, 32, 0, 0),
            VersionInfo(5, 24, 2, 43, 0, 0),
            VersionInfo(6, 16, 4, 27, 0, 0),
            VersionInfo(7, 18, 4, 31, 0, 0),
            VersionInfo(8, 22, 2, 38, 2, 39),
            VersionInfo(9, 22, 3, 36, 2, 37),
            VersionInfo(10, 26, 4, 43, 1, 44),
        )

        private val ALIGNMENT_POSITIONS = mapOf(
            2 to intArrayOf(6, 18),
            3 to intArrayOf(6, 22),
            4 to intArrayOf(6, 26),
            5 to intArrayOf(6, 30),
            6 to intArrayOf(6, 34),
            7 to intArrayOf(6, 22, 38),
            8 to intArrayOf(6, 24, 42),
            9 to intArrayOf(6, 26, 46),
            10 to intArrayOf(6, 28, 50),
        )

        /**
         * Encodes [text] as UTF-8 in byte mode. Picks the smallest version that fits; [mask] pins
         * the mask pattern (0–7) instead of choosing the lowest-penalty one. Returns null when the
         * text does not fit the supported versions or the mask is out of range.
         */
        fun encode(text: String, mask: Int? = null): QrCode? {
            if (mask != null && mask !in 0..7) return null
            val bytes = text.encodeToByteArray()
            val info = VERSIONS.firstOrNull { info ->
                val countBits = if (info.version <= 9) 8 else 16
                if (bytes.size >= (1 shl countBits)) return@firstOrNull false
                4 + countBits + bytes.size * 8 <= info.totalDataCodewords * 8
            } ?: return null
            val dataCodewords = buildDataCodewords(info, bytes)
            val codewords = interleave(info, dataCodewords)
            val size = info.version * 4 + 17
            val base = buildFunctionPatterns(info, size)
            if (mask != null) return render(info, size, base, codewords, mask)

            var best: QrCode? = null
            var bestPenalty = Int.MAX_VALUE
            for (candidate in 0..7) {
                val code = render(info, size, base, codewords, candidate)
                val penalty = penalty(code)
                if (penalty < bestPenalty) {
                    bestPenalty = penalty
                    best = code
                }
            }
            return best
        }

        // ---------------------------------------------------------------- encoding

        private class BitBuffer {
            private val bits = ArrayList<Boolean>()

            fun append(value: Int, length: Int) {
                for (i in length - 1 downTo 0) bits += ((value ushr i) and 1) == 1
            }

            fun appendByte(byte: Int) = append(byte and 0xFF, 8)

            val size: Int get() = bits.size

            fun toBytes(): IntArray {
                val out = IntArray((bits.size + 7) / 8)
                for ((index, bit) in bits.withIndex()) {
                    if (bit) out[index / 8] = out[index / 8] or (1 shl (7 - index % 8))
                }
                return out
            }
        }

        private fun buildDataCodewords(info: VersionInfo, bytes: ByteArray): IntArray {
            val buffer = BitBuffer()
            val countBits = if (info.version <= 9) 8 else 16
            buffer.append(0b0100, 4) // byte mode
            buffer.append(bytes.size, countBits)
            for (byte in bytes) buffer.appendByte(byte.toInt())

            val capacityBits = info.totalDataCodewords * 8
            val terminator = minOf(4, capacityBits - buffer.size)
            buffer.append(0, terminator)
            while (buffer.size % 8 != 0) buffer.append(0, 1)
            var pad = 0xEC
            while (buffer.size < capacityBits) {
                buffer.appendByte(pad)
                pad = if (pad == 0xEC) 0x11 else 0xEC
            }
            return buffer.toBytes()
        }

        private fun interleave(info: VersionInfo, data: IntArray): IntArray {
            val dataBlocks = ArrayList<IntArray>()
            var offset = 0
            repeat(info.group1Blocks) {
                dataBlocks += data.copyOfRange(offset, offset + info.group1Data)
                offset += info.group1Data
            }
            repeat(info.group2Blocks) {
                dataBlocks += data.copyOfRange(offset, offset + info.group2Data)
                offset += info.group2Data
            }
            val ecBlocks = dataBlocks.map { reedSolomon(it, info.ecPerBlock) }
            val out = ArrayList<Int>(data.size + ecBlocks.size * info.ecPerBlock)
            val maxData = maxOf(info.group1Data, info.group2Data)
            for (i in 0 until maxData) {
                for (block in dataBlocks) if (i < block.size) out += block[i]
            }
            for (i in 0 until info.ecPerBlock) {
                for (block in ecBlocks) out += block[i]
            }
            return out.toIntArray()
        }

        // ---------------------------------------------------------------- Reed–Solomon over GF(256)

        private val GF_EXP = IntArray(512)
        private val GF_LOG = IntArray(256)

        init {
            var value = 1
            for (i in 0 until 255) {
                GF_EXP[i] = value
                GF_LOG[value] = i
                value = value shl 1
                if (value and 0x100 != 0) value = value xor 0x11D
            }
            for (i in 255 until 512) GF_EXP[i] = GF_EXP[i - 255]
        }

        private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

        private fun reedSolomon(data: IntArray, ecCount: Int): IntArray {
            // g(x) = product of (x + alpha^i) for i in 0 until ecCount; index = coefficient of x^k.
            var generator = IntArray(ecCount + 1)
            generator[0] = 1
            for (i in 0 until ecCount) {
                val root = GF_EXP[i]
                val next = IntArray(ecCount + 1)
                for (k in 0..ecCount) {
                    val coefficient = generator[k]
                    if (coefficient == 0) continue
                    next[k + 1] = next[k + 1] xor coefficient
                    next[k] = next[k] xor gfMul(coefficient, root)
                }
                generator = next
            }
            val remainder = IntArray(ecCount)
            for (byte in data) {
                val factor = byte xor remainder[ecCount - 1]
                for (k in ecCount - 1 downTo 1) remainder[k] = remainder[k - 1]
                remainder[0] = 0
                for (k in 0 until ecCount) remainder[k] = remainder[k] xor gfMul(generator[k], factor)
            }
            return IntArray(ecCount) { remainder[ecCount - 1 - it] }
        }

        // ---------------------------------------------------------------- function patterns

        private class Grid(val size: Int) {
            val modules = BooleanArray(size * size)
            val function = BooleanArray(size * size)

            fun setFunction(x: Int, y: Int, dark: Boolean) {
                if (x !in 0 until size || y !in 0 until size) return
                val index = y * size + x
                modules[index] = dark
                function[index] = true
            }

            fun copy(): Grid {
                val next = Grid(size)
                modules.copyInto(next.modules)
                function.copyInto(next.function)
                return next
            }
        }

        private fun buildFunctionPatterns(info: VersionInfo, size: Int): Grid {
            val grid = Grid(size)
            // Timing patterns first: the finder patterns overwrite their ends below.
            for (i in 0 until size) {
                grid.setFunction(6, i, i % 2 == 0)
                grid.setFunction(i, 6, i % 2 == 0)
            }
            // Finder patterns with their white separators.
            for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) {
                for (dy in -4..4) {
                    for (dx in -4..4) {
                        val distance = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        grid.setFunction(cx + dx, cy + dy, distance != 2 && distance != 4)
                    }
                }
            }
            // Alignment patterns (skipped only at the three finder corners, by index — the patterns
            // at (6, mid) and (mid, 6) are real and overwrite the timing lines).
            val positions = ALIGNMENT_POSITIONS[info.version]
            if (positions != null) {
                val last = positions.lastIndex
                for (yi in positions.indices) {
                    for (xi in positions.indices) {
                        if ((xi == 0 && yi == 0) || (xi == 0 && yi == last) || (xi == last && yi == 0)) continue
                        val cx = positions[xi]
                        val cy = positions[yi]
                        for (dy in -2..2) {
                            for (dx in -2..2) {
                                val distance = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                                grid.setFunction(cx + dx, cy + dy, distance != 1)
                            }
                        }
                    }
                }
            }
            // Reserve and write format info (rewritten per mask in render(), cells stay functional).
            drawFormatBits(grid, size, mask = 0)
            if (info.version >= 7) drawVersionBits(grid, size, info.version)
            grid.setFunction(8, size - 8, true) // the fixed dark module
            return grid
        }

        private fun drawFormatBits(grid: Grid, size: Int, mask: Int) {
            val data = (EC_LEVEL_M shl 3) or mask
            var remainder = data
            repeat(10) { remainder = (remainder shl 1) xor ((remainder shr 9) * 0x537) }
            val bits = ((data shl 10) or remainder) xor 0x5412
            for (i in 0..5) grid.setFunction(8, i, (bits shr i) and 1 == 1)
            grid.setFunction(8, 7, (bits shr 6) and 1 == 1)
            grid.setFunction(8, 8, (bits shr 7) and 1 == 1)
            grid.setFunction(7, 8, (bits shr 8) and 1 == 1)
            for (i in 9..14) grid.setFunction(14 - i, 8, (bits shr i) and 1 == 1)
            for (i in 0..7) grid.setFunction(size - 1 - i, 8, (bits shr i) and 1 == 1)
            for (i in 8..14) grid.setFunction(8, size - 15 + i, (bits shr i) and 1 == 1)
        }

        private fun drawVersionBits(grid: Grid, size: Int, version: Int) {
            var remainder = version
            repeat(12) { remainder = (remainder shl 1) xor ((remainder shr 11) * 0x1F25) }
            val bits = (version shl 12) or remainder
            for (i in 0 until 18) {
                val dark = (bits shr i) and 1 == 1
                grid.setFunction(i / 3, size - 11 + i % 3, dark)
                grid.setFunction(size - 11 + i % 3, i / 3, dark)
            }
        }

        // ---------------------------------------------------------------- data placement, masking, penalty

        private fun maskBit(mask: Int, x: Int, y: Int): Boolean = when (mask) {
            0 -> (x + y) % 2 == 0
            1 -> y % 2 == 0
            2 -> x % 3 == 0
            3 -> (x + y) % 3 == 0
            4 -> (y / 2 + x / 3) % 2 == 0
            5 -> (x * y) % 2 + (x * y) % 3 == 0
            6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
            else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
        }

        private fun render(info: VersionInfo, size: Int, base: Grid, codewords: IntArray, mask: Int): QrCode {
            val grid = base.copy()
            drawFormatBits(grid, size, mask)
            var bitIndex = 0
            fun nextBit(): Boolean {
                if (bitIndex >= codewords.size * 8) return false
                val value = codewords[bitIndex / 8]
                val bit = (value shr (7 - bitIndex % 8)) and 1 == 1
                bitIndex++
                return bit
            }
            var upward = true
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5 // skip the vertical timing pattern
                for (step in 0 until size) {
                    val y = if (upward) size - 1 - step else step
                    for (column in 0..1) {
                        val x = right - column
                        val index = y * size + x
                        if (grid.function[index]) continue
                        val dark = nextBit() xor maskBit(mask, x, y)
                        grid.modules[index] = dark
                    }
                }
                upward = !upward
                right -= 2
            }
            return QrCode(info.version, mask, grid.modules)
        }

        private fun penalty(code: QrCode): Int {
            val size = code.size
            var score = 0
            // Rule 1: runs of five or more same-colour modules in a row or column.
            for (y in 0 until size) {
                score += runPenalty(size) { i -> code.isDark(i, y) }
            }
            for (x in 0 until size) {
                score += runPenalty(size) { i -> code.isDark(x, i) }
            }
            // Rule 2: 2x2 blocks of one colour.
            for (y in 0 until size - 1) {
                for (x in 0 until size - 1) {
                    val colour = code.isDark(x, y)
                    if (colour == code.isDark(x + 1, y) && colour == code.isDark(x, y + 1) && colour == code.isDark(x + 1, y + 1)) {
                        score += 3
                    }
                }
            }
            // Rule 3: finder-like 1:1:3:1:1 pattern with four light modules on one side.
            for (y in 0 until size) {
                score += patternPenalty(code, horizontal = true, fixed = y)
            }
            for (x in 0 until size) {
                score += patternPenalty(code, horizontal = false, fixed = x)
            }
            // Rule 4: balance of dark and light modules.
            val dark = (0 until size).sumOf { y -> (0 until size).count { x -> code.isDark(x, y) } }
            val percent = dark * 100 / (size * size)
            score += (kotlin.math.abs(percent - 50) / 5) * 10
            return score
        }

        private inline fun runPenalty(size: Int, dark: (Int) -> Boolean): Int {
            var total = 0
            var run = 1
            for (i in 1 until size) {
                if (dark(i) == dark(i - 1)) {
                    run++
                } else {
                    if (run >= 5) total += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) total += 3 + (run - 5)
            return total
        }

        private fun patternPenalty(code: QrCode, horizontal: Boolean, fixed: Int): Int {
            val size = code.size
            val pattern = booleanArrayOf(true, false, true, true, true, false, true)
            var total = 0
            fun dark(i: Int): Boolean = if (horizontal) code.isDark(i, fixed) else code.isDark(fixed, i)
            for (start in 0..size - 7) {
                var matches = true
                for (k in 0..6) {
                    if (dark(start + k) != pattern[k]) {
                        matches = false
                        break
                    }
                }
                if (!matches) continue
                val lightBefore = start >= 4 && (0..3).all { !dark(start - 1 - it) }
                val lightAfter = start + 11 <= size && (0..3).all { !dark(start + 7 + it) }
                if (lightBefore || lightAfter) total += 40
            }
            return total
        }
    }
}
