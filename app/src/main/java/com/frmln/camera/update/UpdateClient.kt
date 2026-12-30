package com.frmln.camera.update

import android.content.Context
import android.content.pm.PackageManager
import com.frmln.camera.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val GITHUB = "https://api.github.com/repos/Omprakash-p06/FRMLN/releases"
private const val TIMEOUT = 20_000
private const val MAX_METADATA = 4_194_304
private const val MAX_REDIRECTS = 4

internal class UpdateClient(private val context: Context) {
    private val base = BuildConfig.UPDATE_FEED.ifBlank { GITHUB }

    fun check(): Release? =
        request("$base?per_page=100", false) { input ->
            val data = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            input.chunks(buffer) { count ->
                require(data.size() + count <= MAX_METADATA)
                data.write(buffer, 0, count)
            }
            latestRelease(data.toString("UTF-8"), BuildConfig.VERSION_NAME)
        }

    fun download(
        release: Release,
        progress: (Int) -> Unit,
    ): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val temp = File.createTempFile("download", ".apk", dir)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            request("$base/assets/${release.assetId}", true) { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    input.chunks(buffer) { count ->
                        total += count
                        require(total <= release.bytes)
                        hash.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        progress((total * PERCENT / release.bytes).toInt())
                    }
                    require(total == release.bytes)
                }
            }
            require(hash.digest().joinToString("") { "%02x".format(it) } == release.digest)
            verify(temp, release.version)
            val target = File(dir, "FRMLN.apk")
            if (!temp.renameTo(target)) throw IOException("Cannot save update")
            return target
        } finally {
            temp.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(
        apk: File,
        version: String,
    ) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val candidate = requireNotNull(pm.getPackageArchiveInfo(apk.path, flags))
        require(candidate.packageName == installed.packageName && candidate.versionName == version)
        require(candidate.longVersionCode > installed.longVersionCode)
        val signers = requireNotNull(installed.signingInfo).apkContentsSigners.toSet()
        require(signers.isNotEmpty() && signers == candidate.signingInfo?.apkContentsSigners?.toSet())
    }

    private fun <T> request(
        address: String,
        binary: Boolean,
        read: (InputStream) -> T,
    ): T {
        var url = URL(address)
        repeat(MAX_REDIRECTS) {
            require(url.protocol == "https" && url.userInfo == null)
            val connection = requireNotNull(url.openConnection() as? HttpsURLConnection)
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = TIMEOUT
                connection.readTimeout = TIMEOUT
                connection.setRequestProperty("Accept", if (binary) "application/octet-stream" else "application/json")
                when (connection.responseCode) {
                    HttpsURLConnection.HTTP_OK -> return connection.inputStream.use(read)
                    HttpsURLConnection.HTTP_MOVED_TEMP, HttpsURLConnection.HTTP_MOVED_PERM ->
                        url = URL(url, requireNotNull(connection.getHeaderField("Location")))
                    else -> throw IOException("Release server unavailable")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    private fun InputStream.chunks(
        buffer: ByteArray,
        consume: (Int) -> Unit,
    ) {
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            consume(count)
        }
    }

    private companion object {
        const val PERCENT = 100
    }
}
