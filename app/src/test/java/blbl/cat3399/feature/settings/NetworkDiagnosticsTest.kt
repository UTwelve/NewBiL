package blbl.cat3399.feature.settings

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class NetworkDiagnosticsTest {
    @Test fun fixedAnonymousGetRequestsReportOnlySafeLabelsAndTimings() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = NetworkDiagnostics.client(false).newBuilder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val code = when (requests.size) {
                1 -> throw UnknownHostException("private-host")
                2 -> throw SSLHandshakeException("private-cert")
                3 -> 404
                4 -> 200
                5 -> throw SocketTimeoutException("private-address")
                else -> 429
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("private-reason")
                .body("private-body".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val report = NetworkDiagnostics.run(client) {}
        assertSame(CookieJar.NO_COOKIES, client.cookieJar)
        assertFalse(client.followRedirects)
        assertEquals(listOf("api.bilibili.com", "api.live.bilibili.com", "bsb.prts.cc", "api.bgm.tv",
            "raw.githubusercontent.com", "api.github.com"), requests.map { it.url.host })
        assertTrue(requests.all { it.url.isHttps && it.method == "GET" && it.body == null && it.headers.names() == setOf("User-Agent") })
        assertEquals(6, Regex("[0-9]+ ms").findAll(report).count())
        for (label in listOf("域名解析失败", "TLS 连接失败", "无片段", "HTTP 200", "超时", "请求过多")) {
            assertTrue(report.contains(label))
        }
        assertFalse(report.contains("private"))
        assertFalse(report.contains("videoID"))
    }

    @Test fun cancellationStopsRemainingServices() = runBlocking {
        val client = NetworkDiagnostics.client(false).newBuilder().addInterceptor { throw UnknownHostException() }.build()
        val visited = mutableListOf<String>()
        val job = launch {
            NetworkDiagnostics.run(client) {
                visited += it
                cancel()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("平台"), visited)
    }
}
