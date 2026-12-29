package com.lazyexec.sift.record

import com.lazyexec.sift.R
import com.lazyexec.sift.core.Names
import com.lazyexec.sift.core.many
import com.lazyexec.sift.core.num
import com.lazyexec.sift.core.str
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
                0 -> str(R.string.plan_everything)
                1 -> Names.label(apps[0])
                else -> str(R.string.plan_apps, Names.label(apps[0]), num(apps.size - 1))
            }

    /** The rest of the plan in a few words. */
    val about
        get() =
            listOfNotNull(
                    if (back > 0) many(R.plurals.plan_from, back) else null,
                    str(R.string.plan_opens).takeIf { launch && apps.isNotEmpty() },
                    str(R.string.plan_crash).takeIf { stopOnCrash && apps.isNotEmpty() },
                    if (minutes > 0) many(R.plurals.plan_after, minutes) else null,
                    if (minPrio > 2) Levels.up(minPrio) else null,
                    str(R.string.plan_filters).takeIf { filters },
                    str(R.string.plan_floating).takeIf { floating },
                )
                .joinToString(" · ")
                .ifEmpty { str(R.string.plan_until) }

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
