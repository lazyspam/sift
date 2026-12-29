package com.lazyexec.sift.ai

import com.lazyexec.sift.app
import com.lazyexec.sift.core.writeSafely
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** A talk with the AI. [log] is exactly what was sent, with personal details already hidden. */
class Answer(val id: Long, val about: String, val log: String, val turns: List<String>, val tokens: Int, val by: String)

object Answers {
    private const val MAX = 50
    private val dir
        get() = File(app.filesDir, "answers").apply { mkdirs() }

    fun ids(): List<Long> =
        dir.list().orEmpty().mapNotNull { it.removeSuffix(".json").toLongOrNull() }.sortedDescending()

    fun load(id: Long): Answer? = runCatching {
        val o = JSONObject(File(dir, "$id.json").readText())
        val t = o.getJSONArray("turns")
        Answer(
            id,
            o.getString("about"),
            o.getString("log"),
            List(t.length()) { t.getString(it) },
            o.getInt("tokens"),
            o.getString("by"),
        )
    }
        .getOrNull()

    fun save(x: Answer) {
        File(dir, "${x.id}.json")
            .writeSafely(
                JSONObject()
                    .put("about", x.about)
                    .put("log", x.log)
                    .put("turns", JSONArray(x.turns))
                    .put("tokens", x.tokens)
                    .put("by", x.by)
                    .toString()
            )
        ids().drop(MAX).forEach(::remove)
    }

    fun remove(id: Long) {
        File(dir, "$id.json").delete()
    }
}
