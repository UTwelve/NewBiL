package blbl.cat3399.feature.bgm

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class BgmSubject(
    val id: Long,
    val day: Int,
    val title: String,
    val cover: String?,
    val score: Double?,
) {
    // Keep a small standalone snapshot so a followed show survives leaving the weekly calendar.
    fun snapshot(): String = JSONObject()
        .put("id", id)
        .put("air_weekday", day)
        .put("name", title)
        .put("images", JSONObject().put("common", cover))
        .put("rating", JSONObject().put("score", score))
        .toString()

    companion object {
        fun parse(obj: JSONObject, day: Int = obj.optInt("air_weekday")): BgmSubject? {
            if (day !in 1..7) return null
            val id = obj.opt("id")?.toString()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            val title = sequenceOf("name_cn", "name")
                .mapNotNull { (obj.opt(it) as? String)?.trim() }
                .firstOrNull { it.isNotEmpty() } ?: return null
            val images = obj.optJSONObject("images")
            val cover = sequenceOf("common", "medium", "large", "small")
                .mapNotNull { images?.opt(it) as? String }
                .mapNotNull(::coverUrl)
                .firstOrNull()
            val score = obj.optJSONObject("rating")?.optDouble("score")?.takeIf { it > 0 && it <= 10 }
            return BgmSubject(id, day, title, cover, score)
        }

        private fun coverUrl(raw: String): String? {
            val url = (if (raw.startsWith("//")) "https:$raw" else raw).toHttpUrlOrNull() ?: return null
            if (url.host != "lain.bgm.tv" || !coverPath.matches(url.encodedPath)) return null
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != (if (url.isHttps) 443 else 80)) return null
            return "https://lain.bgm.tv${url.encodedPath}"
        }

        private val coverPath = Regex("/(r/[0-9]+/)?pic/cover/.+")
    }
}

internal fun parseBgmCalendar(raw: String): List<BgmSubject> {
    val days = JSONArray(raw)
    val subjects = linkedMapOf<Long, BgmSubject>()
    var hasCalendarDay = false
    for (i in 0 until days.length()) {
        val bucket = days.optJSONObject(i) ?: continue
        val day = bucket.optJSONObject("weekday")?.optInt("id") ?: continue
        if (day !in 1..7) continue
        val items = bucket.optJSONArray("items") ?: continue
        hasCalendarDay = true
        for (j in 0 until items.length()) {
            val subject = BgmSubject.parse(items.optJSONObject(j) ?: continue, day) ?: continue
            if (subject.id !in subjects) subjects[subject.id] = subject
        }
    }
    require(hasCalendarDay) { "Invalid Bangumi calendar" }
    return subjects.values.toList()
}
