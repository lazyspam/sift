package com.lazyexec.sift.record

import com.lazyexec.sift.core.Names
import com.lazyexec.sift.logs.Levels
import com.lazyexec.sift.prefs
import org.json.JSONArray
import org.json.JSONObject

/** What to record. No apps means everything. */
data class Plan(
    val apps: List<String> = emptyList(),
    val minPrio: Int = 2,
    val filters: Boolean = false,
    val minutes: Int = 0,
    val back: Int = 0,
    val stopOnCrash: Boolean = false,
    val launch: Boolean = false,
    val floating: Boolean = false,
) {
    fun json() =
        JSONObject()
            .put("apps", JSONArray(apps))
            .put("prio", minPrio)
            .put("filters", filters)
            .put("minutes", minutes)
            .put("back", back)
            .put("crash", stopOnCrash)
            .put("launch", launch)
            .put("floating", floating)

    val label
        get() =
            when (apps.size) {
                0 -> "Everything"
                1 -> Names.label(apps[0])
                else -> "${Names.label(apps[0])} +${apps.size - 1}"
            }

    /** The rest of the plan in a few words. */
    val about
        get() =
            listOfNotNull(
                    "from ${if (back == 1) "a minute" else "$back min"} ago".takeIf { back > 0 },
                    "opens the app".takeIf { launch && apps.isNotEmpty() },
                    "stops when it crashes".takeIf { stopOnCrash && apps.isNotEmpty() },
                    "stops after $minutes min".takeIf { minutes > 0 },
                    "${Levels.NAMES[(minPrio - 2).coerceIn(0, 5)].lowercase()} and up".takeIf { minPrio > 2 },
                    "your filters".takeIf { filters },
                    "floating window".takeIf { floating },
                )
                .joinToString(" · ")
                .ifEmpty { "until you stop it" }
                .replaceFirstChar { it.uppercase() }

    companion object {
        fun of(o: JSONObject): Plan {
            val a = o.optJSONArray("apps")
            return Plan(
                if (a == null) emptyList() else List(a.length()) { a.getString(it) },
                o.optInt("prio", 2),
                o.optBoolean("filters"),
                o.optInt("minutes"),
                o.optInt("back"),
                o.optBoolean("crash"),
                o.optBoolean("launch"),
                o.optBoolean("floating"),
            )
        }

        /** The last one used, for the quick tile and as the starting point of the next. */
        var last: Plan
            get() = runCatching { of(JSONObject(prefs.getString("plan", "{}")!!)) }.getOrDefault(Plan())
            set(v) = prefs.edit().putString("plan", v.json().toString()).apply()
    }
}
