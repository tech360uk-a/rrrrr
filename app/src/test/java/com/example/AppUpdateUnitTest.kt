package com.example

import com.example.gateway.update.AppUpdateVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppUpdateUnitTest {

    private val validSha = "a".repeat(64)

    @Test
    fun `resolveUpdateEndpointUrl prefers custom HTTPS override and rejects HTTP`() {
        assertEquals(
            "https://gateway.example.com/api/v1/releases/latest",
            AppUpdateVerifier.resolveUpdateEndpointUrl("https://gateway.example.com/", "")
        )
        assertEquals(
            "https://releases.example.com/latest.json",
            AppUpdateVerifier.resolveUpdateEndpointUrl(
                "https://gateway.example.com",
                "https://releases.example.com/latest.json"
            )
        )
        assertNull(AppUpdateVerifier.resolveUpdateEndpointUrl("", ""))
        assertNull(AppUpdateVerifier.resolveUpdateEndpointUrl("http://gateway.example.com", ""))
        assertNull(AppUpdateVerifier.resolveUpdateEndpointUrl("https://user:pass@gateway.example.com", ""))
    }

    @Test
    fun `parseReleaseJson validates versionCode HTTPS url and sha256 checksum`() {
        val validJson = """
            {
              "available": true,
              "versionCode": 5,
              "versionName": "1.4.0",
              "apkUrl": "https://gateway.example.com/downloads/alo-1.4.0.apk",
              "sha256": "$validSha",
              "releaseNotes": "Stability improvements",
              "mandatory": false
            }
        """.trimIndent()
        val ok = AppUpdateVerifier.parseReleaseJson(validJson, currentVersionCode = 4)
        assertTrue(ok is AppUpdateVerifier.ParseResult.Available)
        val release = (ok as AppUpdateVerifier.ParseResult.Available).release
        assertEquals(5, release.versionCode)
        assertEquals("1.4.0", release.versionName)
        assertEquals(validSha, release.sha256Hex)

        val upToDate = AppUpdateVerifier.parseReleaseJson(validJson, currentVersionCode = 5)
        assertTrue(upToDate is AppUpdateVerifier.ParseResult.UpToDate)

        val insecureUrl = validJson.replace("https://", "http://")
        assertTrue(AppUpdateVerifier.parseReleaseJson(insecureUrl, 1) is AppUpdateVerifier.ParseResult.Unavailable)

        val badSha = validJson.replace(validSha, "not-a-sha256")
        assertTrue(AppUpdateVerifier.parseReleaseJson(badSha, 1) is AppUpdateVerifier.ParseResult.Unavailable)

        val unavailable = """{"available": false, "reason": "No release yet"}"""
        assertTrue(AppUpdateVerifier.parseReleaseJson(unavailable, 1) is AppUpdateVerifier.ParseResult.Unavailable)
    }

    @Test
    fun `sha256HexOfFile and signing cert match work accurately`() {
        val tmp = File.createTempFile("alo-update-test", ".bin")
        try {
            tmp.writeText("alo-gateway-test-payload")
            assertEquals(
                AppUpdateVerifier.sha256HexOfBytes("alo-gateway-test-payload".toByteArray()),
                AppUpdateVerifier.sha256HexOfFile(tmp)
            )
        } finally {
            tmp.delete()
        }

        val certA = "1".repeat(64)
        val certB = "2".repeat(64)
        assertTrue(AppUpdateVerifier.hasMatchingSigningCert(setOf(certA), setOf(certA)))
        assertFalse(AppUpdateVerifier.hasMatchingSigningCert(setOf(certA), setOf(certB)))
        assertFalse(AppUpdateVerifier.hasMatchingSigningCert(emptySet(), setOf(certA)))
    }
}
