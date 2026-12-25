package app.readingroom

import app.readingroom.update.UpdateManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {
    private val sha = "ab".repeat(32)
    private fun json(code: Int = 6, name: String = "1.5", size: Long = 100, sum: String = sha) =
        """{"versionCode":$code,"versionName":"$name","size":$size,"sha256":"$sum","notes":"n","future":1}"""

    @Test fun readsManifestAndIgnoresUnknownFields() {
        val m = UpdateManifest.parse(json(sum = sha.uppercase()))
        assertEquals(6, m.versionCode)
        assertEquals("1.5", m.versionName)
        assertEquals(sha, m.sha256)
    }

    @Test fun onlyAHigherVersionCodeIsNewer() {
        val m = UpdateManifest.parse(json(code = 6))
        assertTrue(m.isNewerThan(5))
        assertFalse(m.isNewerThan(6))
        assertFalse(m.isNewerThan(7))
    }

    @Test fun rejectsBadManifests() {
        for (bad in listOf(json(code = 0), json(name = " "), json(size = 0), json(size = Long.MAX_VALUE), json(sum = "../x"), "{}", "<html>")) {
            assertThrows(bad, IllegalArgumentException::class.java) { UpdateManifest.parse(bad) }
        }
    }
}
