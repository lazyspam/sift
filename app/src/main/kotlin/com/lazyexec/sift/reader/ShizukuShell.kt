package com.lazyexec.sift.reader

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.lazyexec.sift.BuildConfig
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.str
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import rikka.shizuku.Shizuku

object ShizukuShell {
    private var shell: IShell? = null
    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app, ShellService::class.java))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    @Synchronized
    fun get(): IShell {
        shell
            ?.takeIf { it.asBinder().pingBinder() }
            ?.let {
                return it
            }
        val ready = CountDownLatch(1)
        val c =
            object : ServiceConnection {
                override fun onServiceConnected(n: ComponentName, b: IBinder) {
                    shell = IShell.Stub.asInterface(b)
                    ready.countDown()
                }

                override fun onServiceDisconnected(n: ComponentName) {
                    shell = null
                }
            }
        shell = null
        Shizuku.bindUserService(args, c)
        ready.await(15, TimeUnit.SECONDS)
        return shell ?: throw IOException(str(R.string.access_shizuku_silent))
    }
}

/** Runs inside the Shizuku process (shell or root), not in the app. */
class ShellService() : IShell.Stub() {
    @Suppress("UNUSED_PARAMETER") constructor(context: Context) : this()

    override fun destroy() {
        exitProcess(0)
    }

    override fun start(command: Array<String>): Array<ParcelFileDescriptor> {
        val out = ParcelFileDescriptor.createPipe()
        val input = ParcelFileDescriptor.createPipe()
        // The collector writes straight into the app's pipe: nothing is copied through this process.
        ProcessBuilder(*command)
            .redirectOutput(File("/proc/self/fd/${out[1].fd}"))
            .redirectInput(File("/proc/self/fd/${input[0].fd}"))
            .redirectError(File("/dev/null"))
            .start()
            .also { p -> Thread { p.waitFor() }.start() }
        out[1].close()
        input[0].close()
        return arrayOf(out[0], input[1])
    }
}
