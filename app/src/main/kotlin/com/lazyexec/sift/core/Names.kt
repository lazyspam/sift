package com.lazyexec.sift.core

import com.lazyexec.sift.app
import java.util.concurrent.ConcurrentHashMap

/** uid to app names, cached: asked for on every line. */
object Names {
    private val system =
        mapOf(
            0 to "root",
            1000 to "system",
            1001 to "radio",
            1002 to "bluetooth",
            1010 to "wifi",
            1013 to "media",
            1027 to "nfc",
            1036 to "logd",
            1041 to "audioserver",
            1047 to "cameraserver",
            1073 to "network_stack",
            2000 to "shell",
            9999 to "nobody",
        )
    private val packages = ConcurrentHashMap<Int, List<String>>()
    private val names = ConcurrentHashMap<Int, String>()

    fun packages(uid: Int): List<String> =
        packages.getOrPut(uid) {
            runCatching { app.packageManager.getPackagesForUid(uid)?.toList() }.getOrNull() ?: emptyList()
        }

    /** One package: its name. Several sharing a uid: the shared name, not a random one of them. */
    fun of(uid: Int): String =
        names.getOrPut(uid) {
            val p = packages(uid)
            when {
                system.containsKey(uid) -> system[uid]!!
                p.size == 1 -> p[0]
                p.size > 1 ->
                    runCatching { app.packageManager.getNameForUid(uid) }.getOrNull()?.substringBefore(':') ?: p[0]
                else -> uid.toString()
            }
        }

    fun label(pkg: String): String = runCatching {
        app.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
    }
        .getOrDefault(pkg)

    fun icon(pkg: String) = runCatching { app.packageManager.getApplicationIcon(pkg) }.getOrNull()
}
