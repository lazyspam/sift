package com.lazyexec.sift.core

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.lazyexec.sift.BuildConfig
import com.lazyexec.sift.app
import com.lazyexec.sift.logs.Levels
import com.lazyexec.sift.logs.LogLine
import com.lazyexec.sift.work
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Export {
    fun device() = buildString {
        append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\n")
        append("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        append("Build: ${Build.DISPLAY}\nSecurity patch: ${Build.VERSION.SECURITY_PATCH}\n")
        append("Kernel: ${System.getProperty("os.version")}\nABIs: ${Build.SUPPORTED_ABIS.joinToString()}\n")
        append("Exported by Sift ${BuildConfig.VERSION_NAME} on ${Clock.full(System.currentTimeMillis())}\n")
    }

    fun appInfo(pkg: String) = runCatching {
        val i = app.packageManager.getPackageInfo(pkg, 0)
        @Suppress("DEPRECATION")
        "App: ${Names.label(pkg)} ($pkg)\nVersion: ${i.versionName} (${if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode})\n"
    }
        .getOrDefault("App: $pkg\n")

    fun zip(out: OutputStream, log: File, extra: String = "", more: File? = null) =
        ZipOutputStream(out.buffered()).use { z ->
            for (f in listOfNotNull(log, more?.takeIf { it.exists() })) {
                z.putNextEntry(ZipEntry(f.name))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
            z.putNextEntry(ZipEntry("device.txt"))
            z.write((extra + device()).toByteArray())
            z.closeEntry()
        }

    fun shareZip(c: Context, log: File, extra: String = "", more: File? = null) =
        work({
            val dir =
                File(app.cacheDir, "share").apply {
                    deleteRecursively()
                    mkdirs()
                }
            File(dir, log.nameWithoutExtension + ".zip").also { f ->
                f.outputStream().use { zip(it, log, extra, more) }
            }
        }) {
            share(c, it, "application/zip")
        }

    fun shareText(c: Context, name: String, text: String) =
        work({
            val dir =
                File(app.cacheDir, "share").apply {
                    deleteRecursively()
                    mkdirs()
                }
            File(dir, name).apply { writeText(text) }
        }) {
            share(c, it, "text/plain")
        }

    private fun share(c: Context, f: File, type: String) {
        val uri: Uri = FileProvider.getUriForFile(c, "${BuildConfig.APPLICATION_ID}.files", f)
        c.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND)
                    .setType(type)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply { clipData = ClipData.newRawUri(null, uri) },
                null,
            )
        )
    }
}

/** Every line of an export looks like logcat's threadtime format, so other tools can read it. */
fun LogLine.export(): String {
    val head =
        "${Clock.date(time)} ${Clock.time(time)} ${uid.toString().padStart(5)} ${pid.toString().padStart(5)} ${tid.toString().padStart(5)} ${Levels.letter(prio)} $tag: "
    return if ('\n' in msg) msg.lineSequence().joinToString("\n") { head + it } else head + msg
}
