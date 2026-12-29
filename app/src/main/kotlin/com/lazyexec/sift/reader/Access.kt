package com.lazyexec.sift.reader

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Names
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import rikka.shizuku.Shizuku

enum class Access(val label: String) {
    NONE("Not set up"),
    DIRECT("ADB permission"),
    SHIZUKU("Shizuku"),
    ROOT("Root"),
}

/** The three ways to run the collector. */
object Launcher {
    class Running(val out: InputStream, private val stop: () -> Unit) : Closeable {
        override fun close() = stop()
    }

    val binary
        get() = File(app.applicationInfo.nativeLibraryDir, "libsift.so").path

    val hasReadLogs
        get() = app.checkSelfPermission("android.permission.READ_LOGS") == PackageManager.PERMISSION_GRANTED

    val shizukuInstalled
        get() = Names.icon("moe.shizuku.privileged.api") != null || shizukuRunning

    val shizukuRunning
        get() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    val shizukuGranted
        get() =
            shizukuRunning &&
                runCatching {
                        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    }
                    .getOrDefault(false)

    /** logd wants seconds with nine decimals. */
    fun since(ms: Long) = "--start=${ms / 1000}.${(ms % 1000).toString().padStart(3, '0')}000000"

    /** Only these apps, and what Android itself says about them. */
    fun only(apps: List<String>): List<String> {
        val uids = apps.mapNotNull { p -> runCatching { app.packageManager.getPackageUid(p, 0) % 100_000 }.getOrNull() }
        return listOf(
            "--uids=" + uids.ifEmpty { listOf(-1) }.distinct().joinToString(","),
            "--about=" + apps.joinToString(","),
        )
    }

    fun open(access: Access, args: List<String>): Running =
        when (access) {
            Access.NONE -> throw IOException("Choose how Sift reads logs first")
            Access.DIRECT -> {
                if (!hasReadLogs) throw IOException("The READ_LOGS permission is missing")
                process(ProcessBuilder(listOf(binary) + args))
            }
            Access.ROOT -> process(ProcessBuilder("su", "-c", (listOf("exec", quote(binary)) + args).joinToString(" ")))
            Access.SHIZUKU -> {
                if (!shizukuRunning) throw IOException("Shizuku is not running")
                if (!shizukuGranted) throw IOException("Shizuku has not allowed Sift yet")
                val fds = ShizukuShell.get().start((listOf(binary) + args).toTypedArray())
                Running(ParcelFileDescriptor.AutoCloseInputStream(fds[0])) {
                    runCatching { fds[1].close() }
                    runCatching { fds[0].close() }
                }
            }
        }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun process(b: ProcessBuilder): Running {
        val p = b.redirectError(File("/dev/null")).start()
        return Running(p.inputStream) {
            runCatching { p.outputStream.close() }
            p.destroy()
        }
    }

    /** Runs `probe` and returns its words, e.g. {uid=0, logd=1, kernel=1, anr=1}; empty when it did not run. */
    fun probe(access: Access): Map<String, String> {
        var text = ""
        open(access, listOf("probe")).use { r -> runCatching { Frames(r.out).read({}, {}, { text = it }) } }
        return text.split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }
}
