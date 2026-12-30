package blbl.cat3399.core.account

import android.content.Context
import android.content.SharedPreferences
import blbl.cat3399.core.net.CookieStore
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.prefs.BiliAppAuthSession
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

class AccountSessionStore internal constructor(
    private val prefs: SharedPreferences,
    private val onSessionChanged: () -> Unit = {},
) {
    constructor(context: Context, onSessionChanged: () -> Unit = {}) : this(
        context.applicationContext.getSharedPreferences("blbl_account_sessions", Context.MODE_PRIVATE),
        onSessionChanged,
    )

    // Not an account identifier: even A -> guest -> A invalidates work started on the first visit.
    class Session : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Session>
        val nonce = UUID.randomUUID().toString()
    }

    @Volatile
    var session = Session()
        private set

    val isGuest: Boolean get() = prefs.getBoolean(KEY_GUEST, false)

    @Synchronized
    fun ifCurrent(owner: Session, action: () -> Unit) {
        if (owner === session) action()
    }

    fun sessionCookieJar(store: CookieStore): CookieJar {
        val owner = session
        return object : CookieJar {
            override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(this@AccountSessionStore) {
                if (owner === session) store.loadForRequest(url) else emptyList()
            }

            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = ifCurrent(owner) {
                val accepted = if (isGuest) cookies.filterNot { it.name in LOGIN_COOKIES } else cookies
                store.saveFromResponse(url, accepted)
            }
        }
    }

    private fun sessionChanged() {
        session = Session()
        onSessionChanged()
    }

    data class AccountSummary(
        val id: String,
        val mid: Long,
        val name: String,
        val avatarUrl: String?,
        val isActive: Boolean,
        val updatedAtMs: Long,
    )

    private data class AccountRecord(
        val id: String,
        val mid: Long,
        val name: String,
        val avatarUrl: String?,
        val credentialPrefsJson: JSONObject,
        val cookiesJson: JSONObject,
        val updatedAtMs: Long,
    )

    @Synchronized
    fun accounts(): List<AccountSummary> {
        val activeId = activeAccountId()
        return readRecords()
            .sortedWith(
                compareByDescending<AccountRecord> { it.id == activeId }
                    .thenByDescending { it.updatedAtMs },
            )
            .map { it.toSummary(activeId) }
    }

    @Synchronized
    fun saveCurrentSessionAsActive(
        appPrefs: AppPrefs,
        cookies: CookieStore,
        name: String? = null,
        avatarUrl: String? = null,
        mid: Long? = null,
    ): AccountSummary? {
        if (isGuest) return null
        val record = buildCurrentRecord(appPrefs = appPrefs, cookies = cookies, name = name, avatarUrl = avatarUrl, mid = mid) ?: return null
        val records = readRecords().filterNot { it.id == record.id } + record
        writeRecords(records = records, activeId = record.id)
        return record.toSummary(record.id)
    }

    @Synchronized
    fun enforceGuestOnStartup(appPrefs: AppPrefs, cookies: CookieStore) {
        if (isGuest) clearCurrentSession(appPrefs, cookies)
    }

    private fun checkpoint(appPrefs: AppPrefs, cookies: CookieStore): List<AccountRecord> {
        val records = readRecords()
        if (isGuest || (!cookies.hasSessData() && appPrefs.appAuthSession == null)) return records
        val current = buildCurrentRecord(appPrefs, cookies, accountId = activeAccountId())
            ?: error("无法确认当前帐号，请稍后再试")
        return records.filterNot { it.id == current.id } + current
    }

    @Synchronized
    fun switchToGuest(appPrefs: AppPrefs, cookies: CookieStore) {
        if (isGuest) return
        transition(checkpoint(appPrefs, cookies), appPrefs, cookies) { clearCurrentSession(appPrefs, cookies) }
    }

    @Synchronized
    fun completeLogin(appPrefs: AppPrefs, cookies: CookieStore, auth: BiliAppAuthSession?, received: List<Cookie>) {
        val cookieMid = received.firstOrNull { it.name == "DedeUserID" }?.value?.toLongOrNull()
        val mid = auth?.mid ?: cookieMid
        require(mid != null && mid > 0 && (cookieMid == null || cookieMid == mid))
        require(auth != null || received.any { it.name == "SESSDATA" && it.expiresAt > System.currentTimeMillis() })
        val records = checkpoint(appPrefs, cookies)
        transition(records, appPrefs, cookies) {
            clearCurrentSession(appPrefs, cookies)
            appPrefs.appAuthSession = auth
            cookies.upsertAll(received)
            val record = checkNotNull(buildCurrentRecord(appPrefs, cookies, mid = mid))
            restoreRecord(record, appPrefs, cookies)
            writeRecords(records.filterNot { it.id == record.id } + record, record.id)
        }
    }

    @Synchronized
    fun switchToAccount(
        accountId: String,
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ): AccountSummary? {
        val targetId = accountId.trim().takeIf { it.isNotBlank() } ?: return null
        val currentId = activeAccountId()
        if (currentId == targetId) return readRecords().firstOrNull { it.id == targetId }?.toSummary(targetId)

        val records = checkpoint(appPrefs, cookies)
        val target = records.firstOrNull { it.id == targetId } ?: return null
        activate(records, target, appPrefs, cookies)
        return target.toSummary(target.id)
    }

    @Synchronized
    fun loadActiveAccount(
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ): AccountSummary? {
        val records = readRecords()
        val activeId = activeAccountId()
        val target = records.firstOrNull { it.id == activeId }
        if (target != null) activate(records, target, appPrefs, cookies) else {
            enforceGuestOnStartup(appPrefs, cookies)
            sessionChanged()
        }
        return target?.toSummary(activeId)
    }

    @Synchronized
    fun removeActiveAccountAndActivateNext(
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ): AccountSummary? {
        if (isGuest) return null
        val currentId = activeAccountId() ?: currentMid(appPrefs, cookies)?.let(::accountIdForMid)
        val records = readRecords().filterNot { it.id == currentId }
        val next = records.maxByOrNull { it.updatedAtMs }
        activate(records, next, appPrefs, cookies)
        return next?.let { it.toSummary(it.id) }
    }

    @Synchronized
    fun clearAllAccountsAndCurrentSession(
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ) {
        activate(emptyList(), null, appPrefs, cookies)
    }

    @Synchronized
    fun exportBackupJson(): JSONObject {
        if (isGuest) return JSONObject()
        return JSONObject()
            .put(KEY_SCHEMA, BACKUP_SCHEMA)
            .put(KEY_ACTIVE_ACCOUNT_ID, activeAccountId())
            .put(KEY_ACCOUNTS, JSONArray().also { arr -> readRecords().forEach { arr.put(it.toJson()) } })
    }

    @Synchronized
    fun replaceAllFromBackupJson(root: JSONObject) {
        val records = parseRecords(root.optJSONArray(KEY_ACCOUNTS) ?: JSONArray())
        val activeId = root.stringOrNull(KEY_ACTIVE_ACCOUNT_ID)?.takeIf { id -> records.any { it.id == id } }
        writeRecords(records = records, activeId = activeId)
    }

    @Synchronized
    fun replaceWithCurrentSessionIfPresent(
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ) {
        prefs.edit().clear().commit()
        saveCurrentSessionAsActive(appPrefs = appPrefs, cookies = cookies)
        sessionChanged()
    }

    private fun buildCurrentRecord(
        appPrefs: AppPrefs,
        cookies: CookieStore,
        accountId: String? = null,
        name: String? = null,
        avatarUrl: String? = null,
        mid: Long? = null,
    ): AccountRecord? {
        if (!cookies.hasSessData() && appPrefs.appAuthSession == null) return null
        val records = readRecords()
        val resolvedMid = mid?.takeIf { it > 0L } ?: currentMid(appPrefs, cookies) ?: records.firstOrNull { it.id == accountId }?.mid ?: return null
        if (!matchesIdentity(resolvedMid, appPrefs, cookies)) return null
        val id = accountId ?: accountIdForMid(resolvedMid)
        val old = records.firstOrNull { it.id == id }
        if (old != null && old.mid != resolvedMid) return null
        return AccountRecord(
            id = id,
            mid = resolvedMid,
            name = name.clean() ?: old?.name.clean() ?: "UID $resolvedMid",
            avatarUrl = avatarUrl.clean() ?: old?.avatarUrl.clean(),
            credentialPrefsJson = appPrefs.exportCredentialsSnapshotJson(),
            cookiesJson = cookies.exportSnapshotJson(includeExpired = false),
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun activate(records: List<AccountRecord>, target: AccountRecord?, appPrefs: AppPrefs, cookies: CookieStore) {
        transition(records, appPrefs, cookies) {
            if (target == null) clearCurrentSession(appPrefs, cookies) else restoreRecord(target, appPrefs, cookies)
            writeRecords(records, target?.id)
        }
    }

    private fun transition(records: List<AccountRecord>, appPrefs: AppPrefs, cookies: CookieStore, install: () -> Unit) {
        // A process death between writes must start as guest, never with mixed live credentials.
        writeRecords(records, activeId = null, guest = true)
        try {
            install()
        } catch (e: Exception) {
            prefs.edit().remove(KEY_ACTIVE_ACCOUNT_ID).putBoolean(KEY_GUEST, true).apply()
            clearCurrentSession(appPrefs, cookies)
            throw e
        } finally {
            sessionChanged()
        }
    }

    private fun matchesIdentity(mid: Long, appPrefs: AppPrefs, cookies: CookieStore): Boolean =
        listOfNotNull(appPrefs.appAuthSession?.mid, cookies.getCookieValue("DedeUserID")?.toLongOrNull()).all { it == mid }

    private fun restoreRecord(
        record: AccountRecord,
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ) {
        appPrefs.replaceCredentialsFromSnapshotJson(JSONObject(record.credentialPrefsJson.toString()))
        cookies.replaceAllFromJson(JSONObject(record.cookiesJson.toString()), sync = true)
        check(matchesIdentity(record.mid, appPrefs, cookies))
    }

    private fun clearCurrentSession(
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ) {
        try {
            cookies.replaceAllFromJson(JSONObject(), sync = true)
        } finally {
            appPrefs.buvidActivatedMid = 0L
            appPrefs.buvidActivatedEpochDay = -1L
            appPrefs.replaceCredentialsFromSnapshotJson(JSONObject())
        }
    }

    private fun currentMid(
        appPrefs: AppPrefs,
        cookies: CookieStore,
    ): Long? =
        appPrefs.appAuthSession?.mid?.takeIf { it > 0L }
            ?: cookies.getCookieValue("DedeUserID")?.trim()?.toLongOrNull()?.takeIf { it > 0L }

    private fun activeAccountId(): String? = prefs.getString(KEY_ACTIVE_ACCOUNT_ID, null)?.trim()?.takeIf { it.isNotBlank() }

    private fun readRecords(): List<AccountRecord> {
        val raw = prefs.getString(KEY_ACCOUNTS, null)?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatching { parseRecords(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    private fun writeRecords(
        records: List<AccountRecord>,
        activeId: String?,
        guest: Boolean = activeId == null && records.isNotEmpty(),
    ) {
        val validActiveId = activeId?.takeIf { id -> records.any { it.id == id } }
        val arr = JSONArray()
        records.sortedByDescending { it.updatedAtMs }.forEach { arr.put(it.toJson()) }
        val previousRecords = prefs.getString(KEY_ACCOUNTS, null)
        val previousActive = activeAccountId()
        val previousGuest = isGuest
        val editor = prefs.edit().putString(KEY_ACCOUNTS, arr.toString())
        if (validActiveId == null) editor.remove(KEY_ACTIVE_ACCOUNT_ID) else editor.putString(KEY_ACTIVE_ACCOUNT_ID, validActiveId)
        if (!editor.putBoolean(KEY_GUEST, guest).commit()) {
            // SharedPreferences updates its in-memory view even on a failed disk commit.
            prefs.edit().putString(KEY_ACCOUNTS, previousRecords).putString(KEY_ACTIVE_ACCOUNT_ID, previousActive)
                .putBoolean(KEY_GUEST, previousGuest).apply()
            error("保存帐号状态失败")
        }
    }

    private fun parseRecords(arr: JSONArray): List<AccountRecord> {
        val out = ArrayList<AccountRecord>(arr.length())
        val seen = HashSet<String>(arr.length() * 2)
        for (index in 0 until arr.length()) {
            val obj = arr.optJSONObject(index) ?: continue
            val id = obj.stringOrNull(KEY_ID) ?: continue
            if (!seen.add(id)) continue
            val mid = obj.longOrNull(KEY_MID)?.takeIf { it > 0L } ?: continue
            out.add(
                AccountRecord(
                    id = id,
                    mid = mid,
                    name = obj.stringOrNull(KEY_NAME) ?: "UID $mid",
                    avatarUrl = obj.stringOrNull(KEY_AVATAR_URL),
                    credentialPrefsJson = obj.optJSONObject(KEY_PREFS) ?: continue,
                    cookiesJson = obj.optJSONObject(KEY_COOKIES) ?: continue,
                    updatedAtMs = obj.longOrNull(KEY_UPDATED_AT_MS)?.takeIf { it > 0L } ?: 0L,
                ),
            )
        }
        return out
    }

    private fun AccountRecord.toSummary(activeId: String?): AccountSummary =
        AccountSummary(
            id = id,
            mid = mid,
            name = name,
            avatarUrl = avatarUrl.clean(),
            isActive = id == activeId,
            updatedAtMs = updatedAtMs,
        )

    private fun AccountRecord.toJson(): JSONObject =
        JSONObject()
            .put(KEY_ID, id)
            .put(KEY_MID, mid)
            .put(KEY_NAME, name)
            .put(KEY_AVATAR_URL, avatarUrl)
            .put(KEY_PREFS, credentialPrefsJson)
            .put(KEY_COOKIES, cookiesJson)
            .put(KEY_UPDATED_AT_MS, updatedAtMs)

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotBlank() }

    private fun JSONObject.stringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").trim().takeIf { it.isNotBlank() }
    }

    private fun JSONObject.longOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        return when (val value = opt(key)) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    }

    private companion object {
        private val LOGIN_COOKIES = setOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid")
        private const val BACKUP_SCHEMA = 1
        private const val KEY_SCHEMA = "schema"
        private const val KEY_ACTIVE_ACCOUNT_ID = "active_account_id"
        private const val KEY_GUEST = "guest"
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_ID = "id"
        private const val KEY_MID = "mid"
        private const val KEY_NAME = "name"
        private const val KEY_AVATAR_URL = "avatar_url"
        private const val KEY_PREFS = "prefs"
        private const val KEY_COOKIES = "cookies"
        private const val KEY_UPDATED_AT_MS = "updated_at_ms"

        private fun accountIdForMid(mid: Long): String = "mid:$mid"
    }
}
