package com.example

import com.example.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class AppUpdaterTest {
    private fun release(
        installed: Long = 2,
        name: String = BuildConfig.APPLICATION_ID,
        digest: String = "a".repeat(64),
        size: Long = 244_000_000
    ) = AppUpdater.parseRelease(name, 3, "1.2", digest, size, installed)

    @Test
    fun onlyNewerVersionsAreOffered() {
        assertEquals(3L, release()?.versionCode)
        assertNull(release(installed = 3))
        assertNull(release(installed = 4))
    }

    @Test
    fun rejectsWrongPackageAndInvalidIntegrityMetadata() {
        assertThrows(IOException::class.java) {
            release(name = "com.other.app")
        }
        assertThrows(IOException::class.java) {
            release(digest = "bad")
        }
        assertThrows(IOException::class.java) {
            release(size = 800L * 1024L * 1024L)
        }
    }
}
