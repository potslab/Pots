package com.pusios.pots.update

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * SHA-256 against the FIPS 180-4 vectors, plus the two properties the download depends on:
 * the digest is computed over a stream (chunks are not buffered) and the padding edge cases
 * (55/56/57, 64/65 bytes) are handled, since a wrong pad silently accepts the wrong file.
 */
class Sha256Test {

    @Test
    fun hashesTheEmptyMessage() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha256Hex(ByteArray(0)))
    }

    @Test
    fun hashesTheAbcVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc".encodeToByteArray()))
    }

    @Test
    fun hashesTheTwoBlockVector() {
        val message = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"

        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            sha256Hex(message.encodeToByteArray()),
        )
    }

    @Test
    fun hashesAMillionRepetitions() {
        assertEquals(
            "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0",
            sha256Hex(ByteArray(1_000_000) { 'a'.code.toByte() }),
        )
    }

    @Test
    fun everyPaddingBoundaryIsHashedCorrectly() {
        val expected = mapOf(
            55 to "9f4390f8d30c2dd92ec9f095b65e2b9ae9b0a925a5258e241c9f1e910f734318",
            56 to "b35439a4ac6f0948b6d6f9e3c6af0f5f590ce20f1bde7090ef7970686ec6738a",
            57 to "f13b2d724659eb3bf47f2dd6af1accc87b81f09f59f2b75e5c0bed6589dfe8c6",
            63 to "7d3e74a05d7db15bce4ad9ec0658ea98e3f06eeecf16b4c6fff2da457ddc2f34",
            64 to "ffe054fe7ae0cb6dc65c3af9b61d5209f439851db43d0ba5997337df154668eb",
            65 to "635361c48bb9eab14198e76ea8ab7f1a41685d6ad62aa9146d301d4f17eb0ae0",
            128 to "6836cf13bac400e9105071cd6af47084dfacad4e5e302c94bfed24e013afb73e",
        )

        for ((size, digest) in expected) {
            assertEquals(digest, sha256Hex(ByteArray(size) { 'a'.code.toByte() }), "$size bytes of 'a'")
        }
    }

    @Test
    fun chunkedFeedingMatchesTheWholeBuffer() {
        val payload = ByteArray(1000) { (it * 31 and 0xff).toByte() }
        val expected = sha256Hex(payload)

        for (chunk in listOf(1, 3, 63, 64, 65, 999, 1000)) {
            val hasher = Sha256()
            var offset = 0
            while (offset < payload.size) {
                val take = minOf(chunk, payload.size - offset)
                hasher.update(payload, offset, take)
                offset += take
            }
            assertEquals(expected, hasher.hexDigest(), "chunk size $chunk")
        }
    }
}
