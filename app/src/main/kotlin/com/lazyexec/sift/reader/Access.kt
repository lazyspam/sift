package com.lazyexec.sift.reader

import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.str
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import rikka.shizuku.Shizuku

enum class Access(private val text: Int) {
    NONE(R.string.not_set_up),
    DIRECT(R.string.access_adb),
    SHIZUKU(R.string.access_shizuku),
    ROOT(R.string.access_root);

    val label
        get() = str(text)
}

/** What the collector could not do, in words. */
fun trouble(status: String): String =
    if (status == "logd-closed") str(R.string.collector_stopped) else str(R.string.collector_trouble, status)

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
            Access.NONE -> throw IOException(str(R.string.access_choose))
            Access.DIRECT -> {
                if (!hasReadLogs) throw IOException(str(R.string.access_no_permission))
                process(ProcessBuilder(listOf(binary) + args))
            }
            Access.ROOT -> process(ProcessBuilder("su", "-c", (listOf("exec", quote(binary)) + args).joinToString(" ")))
            Access.SHIZUKU -> {
                if (!shizukuRunning) throw IOException(str(R.string.access_shizuku_off))
                if (!shizukuGranted) throw IOException(str(R.string.access_shizuku_no))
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
