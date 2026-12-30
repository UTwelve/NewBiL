package blbl.cat3399.feature.settings

import blbl.cat3399.core.net.await
import blbl.cat3399.core.net.ipv4OnlyDns
import blbl.cat3399.core.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

internal object NetworkDiagnostics {
    // Never use account clients, user-configured servers, mirrors or a recently watched video.
    private enum class Service(val label: String, val url: String) {
        PLATFORM("平台", "https://api.bilibili.com/x/web-interface/popular?pn=1&ps=1"),
        LIVE("直播", "https://api.live.bilibili.com/room/v1/Area/getList"),
        SKIP("空降助手", "${AppPrefs.DEFAULT_PLAYER_AUTO_SKIP_SERVER_BASE_URL}/api/skipSegments?videoID=BV17x411w7KC"),
        CALENDAR("Bangumi 主站", "https://api.bgm.tv/calendar"),
        BACKUP("Bangumi 备用", "https://raw.githubusercontent.com/UTwelve/NewBiL/bgm-data/calendar.json"),
        UPDATES("GitHub 更新", "https://api.github.com/repos/UTwelve/NewBiL/releases?per_page=1"),
    }

    fun client(ipv4Only: Boolean): OkHttpClient = OkHttpClient.Builder()
        .dns(ipv4OnlyDns { ipv4Only })
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    suspend fun run(client: OkHttpClient, onService: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        for (service in Service.entries) {
            currentCoroutineContext().ensureActive()
            onService(service.label)
            val request = Request.Builder().url(service.url)
                .header("User-Agent", "UTwelve/NewBiL (https://github.com/UTwelve/NewBiL)")
                .build()
            val start = System.nanoTime()
            val status = try {
                withTimeoutOrNull(5_000L) {
                    client.newCall(request).await().use { response ->
                        val hint = when {
                            response.code == 404 && service == Service.SKIP -> "已响应，无片段"
                            response.isSuccessful && response.body?.contentType()?.subtype == "html" -> "返回网页，非接口数据"
                            response.isSuccessful -> "已响应"
                            response.code in 300..399 -> "重定向，未跟随"
                            response.code == 429 -> "请求过多"
                            response.code in 500..599 -> "服务异常"
                            else -> "请求未成功"
                        }
                        "$hint (HTTP ${response.code})"
                    }
                } ?: "超时"
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Exception messages can include addresses and request details.
                when (e) {
                    is UnknownHostException -> "域名解析失败"
                    is SSLException -> "TLS 连接失败"
                    is InterruptedIOException -> "超时"
                    is ConnectException -> "无法建立连接"
                    else -> "网络异常"
                }
            }
            lines += "${service.label} · ${(System.nanoTime() - start) / 1_000_000} ms · $status"
        }
        lines.joinToString("\n") + "\n\n仅检查公开接口的 HTTP 响应，不代表登录或播放可用。"
    }
}
