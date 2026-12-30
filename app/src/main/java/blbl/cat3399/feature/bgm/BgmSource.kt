package blbl.cat3399.feature.bgm

import android.content.Context
import blbl.cat3399.BuildConfig
import blbl.cat3399.core.net.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object BgmSource {
    private val client = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private suspend fun get(url: String): ByteArray {
        val request = Request.Builder().url(url)
            .header("User-Agent", "UTwelve/NewBiL/${BuildConfig.VERSION_NAME} (Android; https://github.com/UTwelve/NewBiL)")
            .build()
        return client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw IOException("Bangumi HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Empty response")
            if (source.request(4L * 1024 * 1024 + 1)) throw IOException("Response too large")
            source.readByteArray()
        }
    }

    suspend fun cover(url: String): ByteArray = get(url)

    data class Schedule(val entries: List<BgmSubject>, val updated: Long) {
        fun isFresh(): Boolean = System.currentTimeMillis() - updated in 0L until TimeUnit.HOURS.toMillis(3)
    }

    private fun cache(context: Context) = context.getSharedPreferences("bgm_calendar", Context.MODE_PRIVATE)
    private fun saved(context: Context) = context.getSharedPreferences("bgm_follows", Context.MODE_PRIVATE)

    suspend fun cached(context: Context): Schedule? = withContext(Dispatchers.IO) {
        val prefs = cache(context)
        val raw = prefs.getString("calendar", null) ?: return@withContext null
        runCatching { Schedule(parseBgmCalendar(raw), prefs.getLong("updated", 0L)) }.getOrNull()
    }

    suspend fun refresh(context: Context): Schedule = withContext(Dispatchers.IO) {
        val raw = get("https://api.bgm.tv/calendar").decodeToString()
        val schedule = Schedule(parseBgmCalendar(raw), System.currentTimeMillis())
        // Never replace a usable calendar with an empty upstream response.
        if (schedule.entries.isEmpty()) throw IOException("Empty calendar")
        cache(context).edit().putString("calendar", raw).putLong("updated", schedule.updated).apply()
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
