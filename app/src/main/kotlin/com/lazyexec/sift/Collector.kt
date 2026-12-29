package com.lazyexec.sift

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import rikka.shizuku.Shizuku
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.system.exitProcess

enum class Access(val label: String) { NONE("Not set up"), DIRECT("ADB permission"), SHIZUKU("Shizuku"), ROOT("Root") }

/** The three ways to run the collector. */
object Launcher {
    class Running(val out: InputStream, private val stop: () -> Unit) : Closeable { override fun close() = stop() }

    val binary get() = File(app.applicationInfo.nativeLibraryDir, "libsift.so").path

    val hasReadLogs get() = app.checkSelfPermission("android.permission.READ_LOGS") == PackageManager.PERMISSION_GRANTED
    val shizukuInstalled get() = Names.icon("moe.shizuku.privileged.api") != null || shizukuRunning
    val shizukuRunning get() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    val shizukuGranted get() = shizukuRunning && runCatching { !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)

    /** logd wants seconds with nine decimals. */
    fun since(ms: Long) = "--start=${ms / 1000}.${(ms % 1000).toString().padStart(3, '0')}000000"

    /** Only these apps, and what Android itself says about them. */
    fun only(apps: List<String>): List<String> {
        val uids = apps.mapNotNull { p -> runCatching { app.packageManager.getPackageUid(p, 0) % 100_000 }.getOrNull() }
        return listOf("--uids=" + uids.ifEmpty { listOf(-1) }.distinct().joinToString(","), "--about=" + apps.joinToString(","))
    }

    fun open(access: Access, args: List<String>): Running = when (access) {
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
            Running(ParcelFileDescriptor.AutoCloseInputStream(fds[0])) { runCatching { fds[1].close() }; runCatching { fds[0].close() } }
        }
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun process(b: ProcessBuilder): Running {
        val p = b.redirectError(File("/dev/null")).start()
        return Running(p.inputStream) { runCatching { p.outputStream.close() }; p.destroy() }
    }

    /** Runs `probe` and returns its words, e.g. {uid=0, logd=1, kernel=1, anr=1}; empty when it did not run. */
    fun probe(access: Access): Map<String, String> {
        var text = ""
        open(access, listOf("probe")).use { r -> runCatching { Frames(r.out).read({ }, { }, { text = it }) } }
        return text.split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }
}

object ShizukuShell {
    private var shell: IShell? = null
    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app, ShellService::class.java)).daemon(false).processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
    }

    @Synchronized fun get(): IShell {
        shell?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        val ready = CountDownLatch(1)
        val c = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) { shell = IShell.Stub.asInterface(b); ready.countDown() }
            override fun onServiceDisconnected(n: ComponentName) { shell = null }
        }
        shell = null
        Shizuku.bindUserService(args, c)
        ready.await(15, TimeUnit.SECONDS)
        return shell ?: throw IOException("Shizuku did not answer")
    }
}

/** Runs inside the Shizuku process (shell or root), not in the app. */
class ShellService() : IShell.Stub() {
    @Suppress("UNUSED_PARAMETER") constructor(context: Context) : this()

    override fun destroy() { exitProcess(0) }

    override fun start(command: Array<String>): Array<ParcelFileDescriptor> {
        val out = ParcelFileDescriptor.createPipe()
        val input = ParcelFileDescriptor.createPipe()
        // The collector writes straight into the app's pipe: nothing is copied through this process.
        ProcessBuilder(*command)
            .redirectOutput(File("/proc/self/fd/${out[1].fd}"))
            .redirectInput(File("/proc/self/fd/${input[0].fd}"))
            .redirectError(File("/dev/null")).start().also { p -> Thread { p.waitFor() }.start() }
        out[1].close(); input[0].close()
        return arrayOf(out[0], input[1])
    }

}

/** Decodes the collector's output; blocks until it ends. */
class Frames(private val input: InputStream) {
    private var buf = ByteArray(64 shl 10)
    private val tags = HashMap<String, String>()

    fun read(lines: (List<LogLine>) -> Unit, dropped: (Int) -> Unit, status: (String) -> Unit) {
        var have = 0
        while (true) {
            val n = input.read(buf, have, buf.size - have)
            if (n < 0) return
            have += n
            var at = 0
            val batch = ArrayList<LogLine>()
            val b = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
            while (have - at >= 4) {
                val len = b.getInt(at)
                if (len < 1 || len > 1 shl 20) throw IOException("The collector sent something unreadable")
                if (have - at - 4 < len) { if (len + 4 > buf.size) { buf = buf.copyOf(len + 4) }; break }
                val p = at + 4
                when (b.get(p).toInt()) {
                    1 -> {
                        val tagLen = b.getShort(p + 23).toInt() and 0xffff
                        val tag = String(buf, p + 25, tagLen, Charsets.UTF_8)
                        batch += LogLine(ids.incrementAndGet(), b.getLong(p + 15), b.get(p + 1).toInt().let { if (it == 7) Buffers.KERNEL else it }, b.get(p + 2).toInt().coerceIn(2, 7),
                            b.getInt(p + 3), b.getInt(p + 7), b.getInt(p + 11), tags.getOrPut(tag) { if (tags.size > 4000) tags.clear(); tag },
                            String(buf, p + 25 + tagLen, len - 25 - tagLen, Charsets.UTF_8))
                    }
                    2 -> dropped(b.getInt(p + 1))
                    3 -> { if (batch.isNotEmpty()) { lines(ArrayList(batch)); batch.clear() }; status(String(buf, p + 1, len - 1)) }
                }
                at += 4 + len
            }
            if (batch.isNotEmpty()) lines(batch)
            if (at > 0) { System.arraycopy(buf, at, buf, 0, have - at); have -= at }
        }
    }

    private companion object { val ids = AtomicLong() }
}
