package com.example

import com.example.data.BackendRoutes
import com.example.data.model.ConnectionConfig
import com.example.update.AppUpdater
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.EmptyCoroutineContext

class AppUpdaterTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun reconstructsUpdateFromInstalledDataAndPatchBytes() {
        val installed = temporary.newFile().apply { writeText("abcdEFGH") }
        val delta = temporary.newFile()
        DataOutputStream(GZIPOutputStream(delta.outputStream())).use { output ->
            output.writeBytes("QAP1")
            output.writeByte(2)
            output.writeLong(4)
            output.writeInt(4)
            output.writeByte(1)
            output.writeInt(1)
            output.writeByte(33)
            output.writeByte(0)
        }
        val target = temporary.newFile()
        AppUpdater.reconstruct(installed, delta, target, 5, EmptyCoroutineContext)
        assertEquals("EFGH!", target.readText())
        assertThrows(IOException::class.java) {
            AppUpdater.reconstruct(installed, delta, target, 4, EmptyCoroutineContext)
        }
    }

    @Test
    fun usesTrustedLanOnWifiAndFallsBackToPublic() = runTest {
        val local = "http://192.168.31.194:18783"
        val remote = "https://qiqi.example.com"
        val config = ConnectionConfig(lanServerUrl = local, publicServerUrl = remote)
        assertEquals(local, BackendRoutes.selectRoute(config, true) { address, _ -> address == local })
        assertEquals(remote, BackendRoutes.selectRoute(config, true) { _, _ -> false })
        assertEquals(remote, BackendRoutes.selectRoute(config, false) { _, _ -> error("No LAN probe on cellular") })
        assertEquals("", BackendRoutes.selectRoute(config.copy(publicServerUrl = ""), false) { _, _ -> true })
    }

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
