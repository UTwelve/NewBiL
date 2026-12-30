package blbl.cat3399.core.account

import android.content.SharedPreferences
import blbl.cat3399.core.net.CookieStore
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.prefs.BiliAppAuthSession
import java.lang.reflect.Proxy
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestSessionTest {
    private val saved = memoryPreferences()
    private val live = memoryPreferences()
    private val jar = memoryPreferences()
    private var accounts = AccountSessionStore(saved)
    private var prefs = makePrefs()
    private var cookies = CookieStore(jar)
    private val url = "https://example.invalid/".toHttpUrl()

    private fun makePrefs() = AppPrefs(live, { error("No Android context in unit tests") }, { accounts.isGuest })
    private fun cookie(name: String, value: String) = Cookie.Builder().name(name).value(value).domain(url.host).build()
    private fun web(mid: Long) = listOf(cookie("DedeUserID", mid.toString()), cookie("SESSDATA", "fiction-$mid"))
    private fun auth(mid: Long) = checkNotNull(
        BiliAppAuthSession.fromJson(
            JSONObject().put("mid", mid).put("access_token", "fiction-$mid").put("issued_at_ms", 1L).put("appkey", "fiction"),
        ),
    )

    @Test
    fun guestSurvivesRestartAndReturnsToEitherAccountWithoutMixingData() {
        accounts.completeLogin(prefs, cookies, auth(101), web(101))
        prefs.webRefreshToken = "fiction-refresh"
        prefs.gaiaVgateVVoucher = "fiction-voucher"
        prefs.searchHistory = listOf("profile search")
        cookies.upsert(cookie("bili_ticket", "fiction-ticket"))
        accounts.switchToGuest(prefs, cookies)
        assertTrue(accounts.isGuest)
        assertFalse(accounts.accounts().single().isActive)
        assertTrue(accounts.exportBackupJson().length() == 0)
        assertTrue(prefs.searchHistory.isEmpty())
        assertTrue(prefs.exportCredentialsSnapshotJson().length() == 0)
        assertTrue(cookies.loadForRequest(url).isEmpty())
        assertNull(accounts.removeActiveAccountAndActivateNext(prefs, cookies))
        prefs.searchHistory = listOf("guest search")

        // Simulate interruption after recording guest mode but before wiping the live files.
        prefs.appAuthSession = auth(101)
        cookies.upsertAll(web(101))
        accounts = AccountSessionStore(saved)
        prefs = makePrefs()
        cookies = CookieStore(jar)
        accounts.enforceGuestOnStartup(prefs, cookies)
        assertTrue(accounts.isGuest)
        assertNull(prefs.appAuthSession)
        assertFalse(cookies.hasSessData())
        assertNull(accounts.saveCurrentSessionAsActive(prefs, cookies))
        assertNull(accounts.switchToAccount("missing", prefs, cookies))
        assertTrue(accounts.isGuest)

        accounts.completeLogin(prefs, cookies, null, web(202))
        assertFalse(accounts.isGuest)
        assertNull(prefs.appAuthSession)
        assertNull(prefs.webRefreshToken)
        assertNull(cookies.getCookieValue("bili_ticket"))
        accounts.switchToGuest(prefs, cookies)
        assertEquals(listOf("guest search"), prefs.searchHistory)
        assertEquals(2, accounts.accounts().size)
        assertTrue(accounts.accounts().none { it.isActive })
        accounts.switchToAccount("mid:101", prefs, cookies)
        assertEquals(101L, checkNotNull(prefs.appAuthSession?.mid))
        assertEquals("fiction-101", cookies.getCookieValue("SESSDATA"))
        assertEquals("fiction-ticket", cookies.getCookieValue("bili_ticket"))
        assertEquals("fiction-refresh", prefs.webRefreshToken)
        assertEquals("fiction-voucher", prefs.gaiaVgateVVoucher)
        assertEquals(listOf("profile search"), prefs.searchHistory)
        assertEquals(202L, checkNotNull(accounts.removeActiveAccountAndActivateNext(prefs, cookies)).mid)
        assertNull(prefs.appAuthSession)
        assertEquals("fiction-202", cookies.getCookieValue("SESSDATA"))
        assertNull(accounts.removeActiveAccountAndActivateNext(prefs, cookies))
        assertFalse(accounts.isGuest)
        assertFalse(cookies.hasSessData())
        assertTrue(accounts.accounts().isEmpty())
    }

    @Test
    fun staleResponsesAndRelayWorkStayInvalidEvenWhenReturningToTheSameAccount() {
        // A legacy logged-in install can have no multi-account record yet.
        cookies.upsertAll(web(101))
        val owner = accounts.session
        val oldJar = accounts.sessionCookieJar(cookies)
        accounts.switchToGuest(prefs, cookies)
        oldJar.saveFromResponse(url, web(101))
        accounts.sessionCookieJar(cookies).saveFromResponse(url, web(202))
        assertFalse(cookies.hasSessData())
        accounts.switchToAccount("mid:101", prefs, cookies)
        assertNotEquals(owner.nonce, accounts.session.nonce)
        assertTrue(oldJar.loadForRequest(url).isEmpty())
        oldJar.saveFromResponse(url, web(202))
        accounts.ifCurrent(owner) { error("stale work ran") }
        assertEquals("fiction-101", cookies.getCookieValue("SESSDATA"))
    }

    @Test
    fun mismatchedQrResultCannotReplaceActiveSessionOrDropSavedAccounts() {
        accounts.completeLogin(prefs, cookies, auth(101), web(101))
        assertThrows(IllegalArgumentException::class.java) { accounts.completeLogin(prefs, cookies, auth(101), web(202)) }
        assertEquals(101L, accounts.accounts().single().mid)
        assertEquals("fiction-101", cookies.getCookieValue("SESSDATA"))
        accounts.switchToGuest(prefs, cookies)
        accounts.clearAllAccountsAndCurrentSession(prefs, cookies)
        assertTrue(accounts.accounts().isEmpty())
        assertFalse(accounts.isGuest)
    }

    // Only the SharedPreferences operations used by the stores; no files or Android runtime.
    private fun memoryPreferences(): SharedPreferences {
        val data = mutableMapOf<String, Any?>()
        val type = SharedPreferences::class.java
        val editor = SharedPreferences.Editor::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "getAll" -> data.toMap()
                "getString", "getLong", "getBoolean" -> data[args!![0] as String] ?: args[1]
                "edit" -> Proxy.newProxyInstance(editor.classLoader, arrayOf(editor)) { self, op, values ->
                    when (op.name) {
                        "putString", "putLong", "putBoolean" -> self.also { data[values!![0] as String] = values[1] }
                        "remove" -> self.also { data.remove(values!![0] as String) }
                        "clear" -> self.also { data.clear() }
                        "commit" -> true
                        "apply" -> null
                        else -> error(op.name)
                    }
                }
                else -> error(method.name)
            }
        } as SharedPreferences
    }
}
