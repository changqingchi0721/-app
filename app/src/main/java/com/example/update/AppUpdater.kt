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
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

class UpdateFileProvider : FileProvider()

internal data class AndroidRelease(
    val versionCode: Long,
    val versionName: String,
    val sha256: String,
    val bytes: Long,
)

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
            parseRelease(
                release.optString("package_name"), release.optLong("version_code", -1),
                release.optString("version_name"), release.optString("sha256"), release.optLong("size", -1L)
            )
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
        val pending = File.createTempFile("download-", ".part", directory)
        try {
            val get = request(baseUrl, token, "/apk").let { original ->
                original.newBuilder().url(original.url.newBuilder()
                    .addQueryParameter("version_code", release.versionCode.toString()).build()).build()
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            var lastProgress = -1
            client.newCall(get).execute().use { response ->
                if (!response.isSuccessful) throw IOException("下载更新失败（HTTP ${response.code}）")
                val body = response.body ?: throw IOException("电脑端没有返回安装包")
                if (body.contentLength() >= 0 && body.contentLength() != release.bytes) {
                    throw IOException("更新包大小与发布说明不一致")
                }
                pending.outputStream().buffered().use { stream ->
                    val buffer = ByteArray(128 * 1024)
                    body.byteStream().use { input ->
                        while (true) {
                            job.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            received += count
                            if (received > release.bytes) throw IOException("更新包大小超出声明")
                            digest.update(buffer, 0, count)
                            stream.write(buffer, 0, count)
                            val percent = (100L * received / release.bytes).toInt()
                            if (percent != lastProgress) {
                                lastProgress = percent
                                progress(percent)
                            }
                        }
                    }
                }
            }
            if (received != release.bytes || digest.digest().hex() != release.sha256) {
                throw IOException("更新包不完整或 SHA-256 校验失败")
            }
            // Android's archive parser expects an APK filename on some SDK versions.
            if (!pending.renameTo(apk)) throw IOException("无法保存更新安装包")
            try {
                verifyPackage(context, apk, release)
            } catch (error: Exception) {
                apk.delete()
                throw error
            }
            for (old in directory.listFiles().orEmpty()) {
                if (old != apk && old.name.matches(Regex("update-[0-9]+\\.apk"))) old.delete()
            }
            apk
        } finally {
            pending.delete()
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
