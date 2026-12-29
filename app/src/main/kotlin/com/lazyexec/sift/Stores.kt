package com.lazyexec.sift

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun File.writeSafely(text: String) {
    val t = File(path + ".tmp")
    t.writeText(text)
    if (!t.renameTo(this)) { delete(); t.renameTo(this) }
}

object Filters {
    private val file get() = File(app.filesDir, "filters.json")
    private var cache: List<Filter>? = null

    @Synchronized fun all(): List<Filter> = cache ?: runCatching { parse(file.readText()) }.getOrDefault(emptyList()).also { cache = it }
    @Synchronized fun save(list: List<Filter>) { cache = list; file.writeSafely(json(list)) }
    fun put(f: Filter) = save(if (all().any { it.id == f.id }) all().map { if (it.id == f.id) f else it } else all() + f)
    fun remove(id: Long) = save(all().filter { it.id != id })

    fun json(list: List<Filter>): String = JSONArray().apply {
        list.forEach { f ->
            put(JSONObject().put("id", f.id).put("name", f.name).put("enabled", f.enabled).put("including", f.including)
                .put("levels", JSONArray(f.levels.sorted())).put("package", f.pkg).put("uid", f.uid).put("pid", f.pid).put("tid", f.tid)
                .put("tag", f.tag).put("content", f.content).put("regex", f.regex).put("caseSensitive", f.caseSensitive))
        }
    }.toString(1)

    fun parse(s: String): List<Filter> {
        val a = JSONArray(s)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val lv = o.optJSONArray("levels")
            Filter(o.optLong("id", System.nanoTime() + i), o.optString("name"), o.optBoolean("enabled", true), o.optBoolean("including", true),
                if (lv == null) emptySet() else (0 until lv.length()).map { lv.getInt(it) }.toSet(), o.optString("package"), o.optString("uid"),
                o.optString("pid"), o.optString("tid"), o.optString("tag"), o.optString("content"), o.optBoolean("regex"), o.optBoolean("caseSensitive"))
        }
    }
}

class Crash(val id: Long, val time: Long, val type: CrashType, val pkg: String, val title: String) {
    val file get() = File(app.filesDir, "crashes/$id.txt")
    /** What the app logged in the minute before. */
    val before get() = File(app.filesDir, "crashes/$id.log")
    val problem by lazy { problem(type, title) }
    /** For lists: the name of an exception says enough, the other kinds need theirs. */
    val line get() = "${problem.name}: ${problem.why}".take(120)
    fun delete() { file.delete(); before.delete() }
}

object Crashes {
    private const val MAX = 500
    private val index get() = File(app.filesDir, "crashes.json")
    private var cache: List<Crash>? = null
    var onChange: (() -> Unit)? = null

    /** newest first */
    @Synchronized fun all(): List<Crash> = cache ?: runCatching {
        val a = JSONArray(index.readText())
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { Crash(it.getLong("id"), it.getLong("time"), CrashType.valueOf(it.getString("type")), it.getString("pkg"), it.getString("title")) }
    }.getOrDefault(emptyList()).also { cache = it }

    @Synchronized fun add(r: CrashReport): Crash? {
        val list = all()
        if (list.any { it.pkg == r.pkg && it.type == r.type && Math.abs(it.time - r.time) < 5 }) return null
        val c = Crash(maxOf(r.time, (list.maxOfOrNull { it.id } ?: 0) + 1), r.time, r.type, r.pkg, r.title.take(300))
        c.file.parentFile!!.mkdirs()
        c.file.writeText(r.text)
        save((list + c).sortedByDescending { it.time })
        return c
    }

    @Synchronized fun remove(ids: Set<Long>) = save(all().filter { c -> if (c.id in ids) { c.delete(); false } else true })

    private fun save(l: List<Crash>) {
        l.drop(MAX).forEach { it.delete() }
        cache = l.take(MAX)
        index.writeSafely(JSONArray().apply {
            cache!!.forEach { put(JSONObject().put("id", it.id).put("time", it.time).put("type", it.type.name).put("pkg", it.pkg).put("title", it.title)) }
        }.toString())
        main.post { onChange?.invoke() }
    }
}

/** A talk with the AI. [log] is exactly what was sent, with personal details already hidden. */
class Answer(val id: Long, val about: String, val log: String, val turns: List<String>, val tokens: Int, val by: String)

object Answers {
    private const val MAX = 50
    private val dir get() = File(app.filesDir, "answers").apply { mkdirs() }
    fun ids(): List<Long> = dir.list().orEmpty().mapNotNull { it.removeSuffix(".json").toLongOrNull() }.sortedDescending()
    fun load(id: Long): Answer? = runCatching {
        val o = JSONObject(File(dir, "$id.json").readText()); val t = o.getJSONArray("turns")
        Answer(id, o.getString("about"), o.getString("log"), List(t.length()) { t.getString(it) }, o.getInt("tokens"), o.getString("by"))
    }.getOrNull()
    fun save(x: Answer) {
        File(dir, "${x.id}.json").writeSafely(JSONObject().put("about", x.about).put("log", x.log).put("turns", JSONArray(x.turns)).put("tokens", x.tokens).put("by", x.by).toString())
        ids().drop(MAX).forEach(::remove)
    }
    fun remove(id: Long) { File(dir, "$id.json").delete() }
}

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
        @Suppress("DEPRECATION") "App: ${Names.label(pkg)} ($pkg)\nVersion: ${i.versionName} (${if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode})\n"
    }.getOrDefault("App: $pkg\n")

    fun zip(out: OutputStream, log: File, extra: String = "", more: File? = null) = ZipOutputStream(out.buffered()).use { z ->
        for (f in listOfNotNull(log, more?.takeIf { it.exists() })) { z.putNextEntry(ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
        z.putNextEntry(ZipEntry("device.txt")); z.write((extra + device()).toByteArray()); z.closeEntry()
    }

    fun shareZip(c: Context, log: File, extra: String = "", more: File? = null) = work({
        val dir = File(app.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        File(dir, log.nameWithoutExtension + ".zip").also { f -> f.outputStream().use { zip(it, log, extra, more) } }
    }) { share(c, it, "application/zip") }

    fun shareText(c: Context, name: String, text: String) = work({
        val dir = File(app.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        File(dir, name).apply { writeText(text) }
    }) { share(c, it, "text/plain") }

    private fun share(c: Context, f: File, type: String) {
        val uri: Uri = FileProvider.getUriForFile(c, "${BuildConfig.APPLICATION_ID}.files", f)
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(null, uri) }, null))
    }
}
