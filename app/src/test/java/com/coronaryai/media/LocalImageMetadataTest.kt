package com.coronaryai.media

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalImageMetadataTest {
    @Test
    fun stableSourceIdUsesValidatedSha256() {
        val hash = "A".repeat(64)
        assertEquals("local-image-sha256-${"a".repeat(64)}", stableLocalImageSourceId(hash, "ignored.jpg"))
    }

    @Test
    fun stableSourceIdFallsBackWhenHashIsInvalid() {
        assertEquals("local-image-study-frame.jpg", stableLocalImageSourceId("not-a-hash", "study-frame.jpg"))
    }

    @Test
    fun parsesExplicitCArmAnglesAndKeepsUnknownValuesNull() {
        assertEquals(30.5, parseCArmAngleDegrees("30.5")!!, 0.0001)
        assertEquals(-45.0, parseCArmAngleDegrees(" -45 ")!!, 0.0001)
        org.junit.Assert.assertNull(parseCArmAngleDegrees(""))
        org.junit.Assert.assertNull(parseCArmAngleDegrees("not-an-angle"))
        org.junit.Assert.assertNull(parseCArmAngleDegrees("181"))
    }

    @Test
    fun sha256MatchesKnownDigestForAsciiInput() {
        val digest = sha256Hex(ByteArrayInputStream("abc".toByteArray(Charsets.UTF_8)))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            digest
        )
    }

    @Test
    fun sha256MatchesKnownDigestForEmptyInput() {
        val digest = sha256Hex(ByteArrayInputStream(ByteArray(0)))
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            digest
        )
    }

    @Test
    fun sha256HandlesInputLargerThanSingleBuffer() {
        val bytes = ByteArray(150_000) { (it % 251).toByte() }
        val actual = sha256Hex(ByteArrayInputStream(bytes))
        val expected = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(expected, actual)
    }
}
