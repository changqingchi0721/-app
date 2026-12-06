package com.example.update

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.CoroutineContext

class UpdateFileProvider : FileProvider()

internal data class AndroidRelease(
    val versionCode: Long,
    val versionName: String,
    val sha256: String,
    val bytes: Long,
    val patch: AndroidPatch? = null,
)

internal data class AndroidPatch(val from: Long, val bytes: Long, val sha256: String, val baseSha256: String)

internal object AppUpdater {
    private const val MaxApkBytes = 700L * 1024L * 1024L
    private const val ApkMime = "application/vnd.android.package-archive"
    private val sha256Pattern = Regex("[0-9a-f]{64}")
    private val versionPattern = Regex("[A-Za-z0-9._-]{1,32}")
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.MINUTES)
        .build()

    private fun request(baseUrl: String, token: String, suffix: String): Request {
        val base = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IOException("电脑端地址无效")
        if (base.query != null || base.fragment != null || base.username.isNotEmpty() ||
            base.password.isNotEmpty() || token.isBlank()
        ) throw IOException("请先配对电脑端")
        val url = base.newBuilder().addPathSegments("api/mobile/update" + suffix).build()
        return Request.Builder().url(url).header("Authorization", "Bearer $token").build()
    }

    suspend fun check(baseUrl: String, token: String): AndroidRelease? = withContext(Dispatchers.IO) {
        client.newCall(request(baseUrl, token, "")).execute().use { response ->
            if (response.code == 404) throw IOException("当前电脑端未提供 App 更新")
            if (!response.isSuccessful) throw IOException("检查更新失败（HTTP ${response.code}）")
            val source = response.body?.source() ?: throw IOException("电脑端没有返回更新信息")
            if (source.request(16_385)) throw IOException("更新信息大小无效")
            val document = JSONObject(source.readUtf8())
            if (!document.optBoolean("ok")) throw IOException("更新信息无效")
            val data = document.getJSONObject("data")
            val release = data.optJSONObject("release") ?: return@withContext null
            val available = parseRelease(
                release.optString("package_name"), release.optLong("version_code", -1),
                release.optString("version_name"), release.optString("sha256"), release.optLong("size", -1L)
            ) ?: return@withContext null
            val patch = release.optJSONObject("patch")?.let {
                AndroidPatch(it.optLong("from_version_code"), it.optLong("size"), it.optString("sha256"),
                    it.optString("base_sha256"))
            }?.takeIf {
                it.from == BuildConfig.VERSION_CODE.toLong() && it.bytes in 1L until available.bytes &&
                    sha256Pattern.matches(it.sha256) && sha256Pattern.matches(it.baseSha256)
            }
            available.copy(patch = patch)
        }
    }

    internal fun parseRelease(
        packageName: String,
        version: Long,
        name: String,
        hash: String,
        size: Long,
        installedVersion: Long = BuildConfig.VERSION_CODE.toLong()
    ): AndroidRelease? {
        if (packageName != BuildConfig.APPLICATION_ID || version !in 1L..2_100_000_000L ||
            !versionPattern.matches(name) || !sha256Pattern.matches(hash) || size !in 1L..MaxApkBytes
        ) throw IOException("更新说明中的包名、版本或校验信息无效")
        return if (version > installedVersion) AndroidRelease(version, name, hash, size) else null
    }

    suspend fun download(
        context: Context,
        baseUrl: String,
        token: String,
        release: AndroidRelease,
        progress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "app_updates")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建更新缓存")
        val apk = File(directory, "update-${release.versionCode}.apk")
        val job = currentCoroutineContext()
        if (apk.isFile && apk.length() == release.bytes && hash(apk, job) == release.sha256) {
            verifyPackage(context, apk, release)
            progress(100)
            return@withContext apk
        }
        val installed = File(context.applicationInfo.sourceDir)
        val patch = release.patch?.takeIf { installed.isFile && hash(installed, job) == it.baseSha256 }
        val pending = if (patch == null) {
            File(directory, "update-${release.versionCode}-${release.sha256.take(16)}.part")
        } else File(directory, "update-${release.versionCode}-${patch.sha256.take(16)}.delta.part")
        val get = request(baseUrl, token, "/apk").let { original ->
            val url = original.url.newBuilder().addQueryParameter("version_code", release.versionCode.toString())
            if (patch != null) url.addQueryParameter("from_version_code", patch.from.toString())
            original.newBuilder().url(url.build()).build()
        }
        transfer(get, pending, patch?.bytes ?: release.bytes, patch?.sha256 ?: release.sha256, job, progress)
        val staged = if (patch == null) pending else File.createTempFile("rebuild-", ".part", directory)
        try {
            if (patch != null) {
                reconstruct(installed, pending, staged, release.bytes, job)
                if (hash(staged, job) != release.sha256) throw IOException("重建的更新包校验失败")
            }
            // Android's archive parser expects an APK filename on some SDK versions.
            if (!staged.renameTo(apk)) throw IOException("无法保存更新安装包")
            try {
                verifyPackage(context, apk, release)
            } catch (error: Exception) {
                apk.delete()
                throw error
            }
            for (old in directory.listFiles().orEmpty()) {
                if (old != apk && old.name.matches(Regex("update-[0-9]+\\.apk"))) old.delete()
            }
            if (patch != null) pending.delete()
            apk
        } finally {
            if (patch != null) staged.delete()
        }
    }

    private fun transfer(
        request: Request, file: File, size: Long, sha256: String, job: CoroutineContext, progress: (Int) -> Unit
    ) {
        if (file.length() > size) file.delete()
        var received = file.length()
        var percent = (100L * received / size).toInt()
        progress(percent)
        if (received < size) {
            val url = request.url.newBuilder().addQueryParameter("offset", received.toString()).build()
            client.newCall(request.newBuilder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("下载更新失败（HTTP ${response.code}）")
                val body = response.body ?: throw IOException("电脑端没有返回安装包")
                if (body.contentLength() >= 0 && body.contentLength() != size - received) {
                    throw IOException("更新下载长度不匹配，请重新检查版本")
                }
                FileOutputStream(file, true).buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    body.byteStream().use { input ->
                        while (received < size) {
                            job.ensureActive()
                            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), size - received).toInt())
                            if (count < 0) throw IOException("连接中断，再点下载可继续")
                            output.write(buffer, 0, count)
                            received += count
                            val next = (100L * received / size).toInt()
                            if (next != percent) {
                                percent = next
                                progress(percent)
                            }
                        }
                    }
                }
            }
        }
        if (hash(file, job) != sha256) {
            file.delete()
            throw IOException("下载内容校验失败，请重新下载")
        }
    }

    internal fun reconstruct(base: File, patch: File, target: File, targetSize: Long, job: CoroutineContext) {
        val buffer = ByteArray(128 * 1024)
        RandomAccessFile(base, "r").use { source ->
            DataInputStream(GZIPInputStream(patch.inputStream())).use { instructions ->
                if (instructions.readInt() != 0x51415031) throw IOException("更新包格式无效")
                target.outputStream().buffered().use { output ->
                    var remaining = targetSize
                    while (true) {
                        val operation = instructions.readUnsignedByte()
                        if (operation == 0) break
                        if (operation !in 1..2) throw IOException("更新指令无效")
                        val offset = if (operation == 2) instructions.readLong() else 0L
                        var count = instructions.readInt()
                        if (count <= 0 || count > remaining ||
                            (operation == 2 && (offset < 0 || offset > source.length() - count))
                        ) throw IOException("更新指令超出安装包")
                        if (operation == 2) source.seek(offset)
                        remaining -= count
                        while (count > 0) {
                            job.ensureActive()
                            val length = minOf(buffer.size, count)
                            if (operation == 2) source.readFully(buffer, 0, length)
                            else instructions.readFully(buffer, 0, length)
                            output.write(buffer, 0, length)
                            count -= length
                        }
                    }
                    if (remaining != 0L || instructions.read() != -1) throw IOException("更新包重建未完成")
                }
            }
        }
    }

    private fun hash(file: File, job: CoroutineContext): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                job.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().hex()
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, file: File, release: AndroidRelease) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        val downloaded = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IOException("下载文件无法解析为安卓安装包")
        if (downloaded.packageName != context.packageName ||
            PackageInfoCompat.getLongVersionCode(downloaded) != release.versionCode ||
            release.versionCode <= PackageInfoCompat.getLongVersionCode(installed)
        ) throw IOException("安装包包名或版本与当前 App 不符")
        val currentSigners = signers(installed)
        if (currentSigners.isEmpty() || currentSigners != signers(downloaded)) {
            throw IOException("安装包签名与当前 App 不一致")
        }
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()
    }

    /** Return false when Android first needs the user to grant installer access. */
    fun openInstaller(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, ApkMime)
            clipData = ClipData.newRawUri("Android 更新", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        return true
    }
}
