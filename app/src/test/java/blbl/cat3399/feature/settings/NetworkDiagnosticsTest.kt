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
                else -> 200
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("private-reason")
                .body("private-body".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val report = NetworkDiagnostics.run(client) {}
        assertSame(CookieJar.NO_COOKIES, client.cookieJar)
        assertFalse(client.followRedirects)
        assertEquals(listOf("api.bilibili.com", "api.live.bilibili.com", "bsb.prts.cc", "api.github.com"), requests.map { it.url.host })
        assertTrue(requests.all { it.url.isHttps && it.method == "GET" && it.body == null && it.headers.names() == setOf("User-Agent") })
        assertEquals(4, Regex("[0-9]+ ms").findAll(report).count())
        for (label in listOf("域名解析失败", "TLS 连接失败", "无片段", "HTTP 200")) {
            assertTrue(report.contains(label))
        }
        assertFalse(report.contains("private"))
        assertFalse(report.contains("videoID"))
    }

    @Test fun timeoutAndRateLimitRemainDistinct() = runBlocking {
        val client = NetworkDiagnostics.client(false).newBuilder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.host == "api.github.com") throw SocketTimeoutException("private-address")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(429).message("private-reason")
                .body("".toResponseBody()).build()
        }.build()
        val report = NetworkDiagnostics.run(client) {}
        assertTrue(report.contains("超时"))
        assertTrue(report.contains("请求过多"))
        assertFalse(report.contains("private"))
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
