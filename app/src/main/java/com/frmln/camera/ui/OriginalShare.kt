@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object OriginalShare {
    fun intent(
        context: Context,
        files: List<Uri>,
    ): Intent {
        require(files.isNotEmpty())
        val resolver = context.contentResolver
        val clip = ClipData.newUri(resolver, "FRMLN", files.first())
        files.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        return Intent().apply {
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (files.size == 1) {
                action = Intent.ACTION_SEND
                type = resolver.getType(files.first()) ?: "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, files.first())
            } else {
                action = Intent.ACTION_SEND_MULTIPLE
                type = "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files))
            }
        }
    }

    fun archive(
        context: Context,
        files: List<Uri>,
        stem: String,
    ): Uri {
        require(files.size == 2)
        val dir = File(context.cacheDir, "share")
        dir.mkdirs()
        dir.listFiles()?.filter { it.extension == "zip" && System.currentTimeMillis() - it.lastModified() > 86400000L }
            ?.forEach { it.delete() }
        val clean = stem.filter { it.isLetterOrDigit() || it == '_' }.take(64)
        val target = File.createTempFile(clean + "-", ".zip", dir)
        try {
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                zip.setLevel(0)
                files.forEachIndexed { index, uri ->
                    val ext = if (index == 0)"jpg" else "dng"
                    zip.putNextEntry(ZipEntry("$clean.$ext"))
                    checkNotNull(context.contentResolver.openInputStream(uri)).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", target)
        } catch (e: java.io.IOException) {
            target.delete()
            throw e
        }
    }
}
