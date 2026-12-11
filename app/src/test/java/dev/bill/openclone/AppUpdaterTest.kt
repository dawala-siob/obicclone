package dev.bill.openclone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun `parseVersionJson reads all fields`() {
        val info = parseVersionJson(
            """
            {
              "versionCode": 11,
              "versionName": "0.5.1",
              "apkUrl": "https://github.com/dawala-siob/openclone/releases/download/terbaru/OpenClone.apk",
              "sha256": "ABCDEF0123",
              "notes": "Perbaikan kecil"
            }
            """.trimIndent(),
        )
        assertEquals(11, info?.versionCode)
        assertEquals("0.5.1", info?.versionName)
        assertEquals(
            "https://github.com/dawala-siob/openclone/releases/download/terbaru/OpenClone.apk",
            info?.apkUrl,
        )
        assertEquals("abcdef0123", info?.sha256)
        assertEquals("Perbaikan kecil", info?.notes)
    }

    @Test
    fun `parseVersionJson tolerates missing optional fields`() {
        val info = parseVersionJson(
            """{"versionCode":10,"versionName":"0.5.0","apkUrl":"https://example.com/a.apk"}""",
        )
        assertEquals(10, info?.versionCode)
        assertNull(info?.sha256)
        assertNull(info?.notes)
    }

    @Test
    fun `parseVersionJson rejects incomplete or insecure payloads`() {
        assertNull(parseVersionJson("{}"))
        assertNull(parseVersionJson("""{"versionName":"0.5.0","apkUrl":"https://e.com/a.apk"}"""))
        assertNull(
            parseVersionJson(
                """{"versionCode":10,"versionName":"0.5.0","apkUrl":"http://e.com/a.apk"}""",
            ),
        )
        assertNull(parseVersionJson("bukan json"))
    }

    @Test
    fun `isUpdateNewer compares version codes`() {
        assertTrue(isUpdateNewer(remoteVersionCode = 11, currentVersionCode = 10))
        assertFalse(isUpdateNewer(remoteVersionCode = 10, currentVersionCode = 10))
        assertFalse(isUpdateNewer(remoteVersionCode = 9, currentVersionCode = 10))
    }

    @Test
    fun `sha256Hex matches known digest`() {
        // SHA-256("abc")
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sha256Hex("abc".toByteArray()),
        )
    }
}
