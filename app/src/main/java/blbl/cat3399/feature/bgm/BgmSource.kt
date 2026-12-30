package blbl.cat3399.feature.bgm

import android.content.Context
import blbl.cat3399.BuildConfig
import blbl.cat3399.core.net.await
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.update.ApkUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object BgmSource {
    private const val OFFICIAL = "https://api.bgm.tv/calendar"
    private const val CONTENTS = "https://api.github.com/repos/UTwelve/NewBiL/contents/calendar.json?ref=bgm-data"
    private const val BACKUP = "https://raw.githubusercontent.com/UTwelve/NewBiL/bgm-data/calendar.json"
    private const val SEED = "bgm/calendar.json"
    private const val TTL = 3L * 60 * 60 * 1000
    private val thumbnail = Regex("[A-Za-z0-9_-]+\\.jpg")
    private val client = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .connectTimeout(4, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    private suspend fun get(url: String): ByteArray {
        val request = Request.Builder().url(url)
            .header("User-Agent", "UTwelve/NewBiL/${BuildConfig.VERSION_NAME} (Android; https://github.com/UTwelve/NewBiL)")
            .apply { if (url == CONTENTS) header("Accept", "application/vnd.github.raw+json") }
            .build()
        return client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw IOException("Bangumi HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Empty response")
            if (source.request(4L * 1024 * 1024 + 1)) throw IOException("Response too large")
            source.readByteArray()
        }
    }

    suspend fun cover(context: Context, url: String): ByteArray {
        val name = url.substringAfterLast('/')
        if (thumbnail.matches(name)) {
            try {
                return context.assets.open("bgm/covers/$name.webp").use { it.readBytes() }
            } catch (_: FileNotFoundException) {
                // New or changed posters are not part of this APK.
            }
        }
        return get(url)
    }

    enum class Origin { BUNDLED, OFFICIAL, BACKUP }

    data class Schedule(val entries: List<BgmSubject>, val updated: Long, val origin: Origin, val checked: Long) {
        fun isFresh(now: Long = System.currentTimeMillis()): Boolean = origin != Origin.BUNDLED && now - checked in 0L until TTL
    }

    private fun cache(context: Context) = context.getSharedPreferences("bgm_calendar", Context.MODE_PRIVATE)
    private fun saved(context: Context) = context.getSharedPreferences("bgm_follows", Context.MODE_PRIVATE)

    internal fun parseWeek(raw: String, origin: Origin, checked: Long): Schedule {
        val snapshot = if (origin == Origin.OFFICIAL) null else JSONObject(raw)
        val updated = snapshot?.getLong("updated") ?: checked
        require(updated > 0)
        val days = snapshot?.getJSONArray("days") ?: JSONArray(raw)
        require(days.length() == 7)
        val weekdays = (0 until days.length()).map { i ->
            val day = days.getJSONObject(i)
            day.getJSONArray("items")
            day.getJSONObject("weekday").getInt("id")
        }
        require(weekdays.sorted() == (1..7).toList())
        val entries = parseBgmCalendar(days.toString())
        require(entries.isNotEmpty())
        return Schedule(entries, updated, origin, checked)
    }

    internal fun initial(cached: Schedule?, bundled: Schedule?): Schedule? =
        if (cached != null && (bundled == null || cached.updated >= bundled.updated)) cached else bundled

    suspend fun cached(context: Context): Schedule? = withContext(Dispatchers.IO) {
        val prefs = cache(context)
        val previous = runCatching {
            val raw = prefs.getString("calendar", null) ?: return@runCatching null
            val origin = if (prefs.getBoolean("backup", false)) Origin.BACKUP else Origin.OFFICIAL
            parseWeek(raw, origin, prefs.getLong("updated", 0L))
        }.getOrNull()
        val seed = runCatching {
            val raw = context.assets.open(SEED).bufferedReader().use { it.readText() }
            parseWeek(raw, Origin.BUNDLED, 0L)
        }.getOrNull()
        initial(previous, seed)
    }

    internal suspend fun fetchWeek(
        mirror: String,
        previous: Schedule?,
        fetch: suspend (String) -> String,
    ): Pair<Schedule, String> {
        val urls = listOfNotNull(OFFICIAL, CONTENTS, BACKUP, ApkUpdater.mirrorPrefix(mirror)?.plus(BACKUP))
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            try {
                val raw = fetch(url)
                val origin = if (url == OFFICIAL) Origin.OFFICIAL else Origin.BACKUP
                val now = System.currentTimeMillis()
                val week = parseWeek(raw, origin, now)
                if (week.updated > now + TTL || week.updated < (previous?.updated ?: 0L)) continue
                return week to raw
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A timeout, an HTML error page or a partial week must not replace a usable calendar.
            }
        }
        throw IOException("No usable Bangumi calendar")
    }

    suspend fun refresh(context: Context, previous: Schedule?): Schedule = withContext(Dispatchers.IO) {
        val (schedule, raw) = fetchWeek(BiliClient.prefs.updateMirror, previous) { get(it).decodeToString() }
        currentCoroutineContext().ensureActive()
        cache(context).edit().putString("calendar", raw).putLong("updated", schedule.checked)
            .putBoolean("backup", schedule.origin == Origin.BACKUP).apply()
        schedule
    }

    suspend fun follows(context: Context): Map<Long, BgmSubject> = withContext(Dispatchers.IO) {
        saved(context).all.values.mapNotNull { raw ->
            runCatching { BgmSubject.parse(JSONObject(raw as String)) }.getOrNull()
        }.associateBy { it.id }
    }

    fun setFollowed(context: Context, item: BgmSubject, followed: Boolean) {
        val key = item.id.toString()
        val edit = saved(context).edit()
        if (followed) edit.putString(key, item.snapshot()) else edit.remove(key)
        edit.apply()
    }
}
