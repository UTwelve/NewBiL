package blbl.cat3399.feature.cast

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import blbl.cat3399.R
import blbl.cat3399.core.account.AccountSessionStore
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.image.ImageUrl
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.model.VideoCard
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.feature.login.QrLoginActivity
import blbl.cat3399.feature.player.PlayerActivity
import blbl.cat3399.feature.risk.GaiaVgateActivity
import com.google.android.material.button.MaterialButton
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Monitors the user's Bilibili "稍后再看" (Watch Later) list while the app is in foreground.
 * When a newly added video is detected (e.g. added from the mobile Bilibili app), prompts the user
 * to play it immediately and marks it for single-item removal upon exiting playback.
 */
object WatchLaterRelayMonitor {
    private const val TAG = "WatchLaterRelay"
    private const val POLL_INTERVAL_MS = 8_000L
    private const val PROMPT_COUNTDOWN_SECONDS = 5

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val removeListeners = java.util.concurrent.CopyOnWriteArraySet<(Long) -> Unit>()
    private val pendingRemovalExpireAtMs = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    private var pollJob: Job? = null
    private var baselineInitialized = false
    private val knownKeys = HashSet<String>()

    @Volatile
    private var resumedActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var activeDialog: Dialog? = null

    private var countdownRunnable: Runnable? = null

    fun onActivityResumed(activity: Activity) {
        resumedActivityRef = WeakReference(activity)
        startIfEnabled()
    }

    fun onActivityPaused(activity: Activity) {
        if (resumedActivityRef?.get() === activity) {
            resumedActivityRef = null
        }
    }

    fun markLocallyAdded(bvid: String?, aid: Long?) {
        val key = stableKey(bvid = bvid, aid = aid) ?: return
        synchronized(knownKeys) {
            knownKeys.add(key)
        }
    }

    fun onSessionChanged() {
        stop()
        pendingRemovalExpireAtMs.clear()
        mainHandler.post {
            if (resumedActivityRef?.get() != null) startIfEnabled()
        }
    }

    @Synchronized
    fun startIfEnabled() {
        if (!BiliClient.prefs.watchLaterRelayEnabled || BiliClient.accounts.isGuest) {
            stop()
            return
        }
        if (pollJob?.isActive == true) return
        val owner = BiliClient.accounts.session
        pollJob =
            scope.launch(owner) {
                AppLog.i(TAG, "started")
                while (isActive) {
                    try {
                        if (BiliClient.prefs.watchLaterRelayEnabled && BiliClient.cookies.hasSessData()) {
                            pollOnce(owner)
                        }
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        AppLog.d(TAG, "poll failed: ${t.message}")
                    }
                    delay(POLL_INTERVAL_MS)
                }
            }
    }

    @Synchronized
    fun stop() {
        pollJob?.cancel()
        pollJob = null
        synchronized(knownKeys) {
            baselineInitialized = false
            knownKeys.clear()
        }
        mainHandler.post {
            dismissActivePrompt()
        }
    }

    private fun dismissActivePrompt() {
        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownRunnable = null
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
    }

    private suspend fun pollOnce(owner: AccountSessionStore.Session) {
        val list = BiliApi.toViewList()
        val keys = list.mapNotNull { stableKey(bvid = it.bvid, aid = it.aid) }
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        val freshCard: VideoCard? =
            synchronized(knownKeys) {
                if (owner !== BiliClient.accounts.session || job?.isActive != true) return
                if (!baselineInitialized) {
                    knownKeys.clear()
                    knownKeys.addAll(keys)
                    baselineInitialized = true
                    return
                }
                val newest =
                    list.firstOrNull { card ->
                        val k = stableKey(bvid = card.bvid, aid = card.aid)
                        k != null && !knownKeys.contains(k)
                    }
                knownKeys.addAll(keys)
                newest
            }

        if (freshCard != null) {
            AppLog.i(TAG, "new watch-later detected bvid=${freshCard.bvid} aid=${freshCard.aid} title=${freshCard.title}")
            mainHandler.post {
                if (owner === BiliClient.accounts.session && job?.isActive == true) promptToPlay(freshCard, owner)
            }
        }
    }

    private fun promptToPlay(card: VideoCard, owner: AccountSessionStore.Session) {
        val activity = resumedActivityRef?.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        if (activity is QrLoginActivity || activity is GaiaVgateActivity) return
        if (activeDialog?.isShowing == true) return

        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_watch_later_relay, null)
        val ivCover = view.findViewById<ImageView>(R.id.iv_cover)
        val tvTitle = view.findViewById<TextView>(R.id.tv_title)
        val tvOwner = view.findViewById<TextView>(R.id.tv_owner)
        val tvCountdown = view.findViewById<TextView>(R.id.tv_countdown)
        val btnPlayNow = view.findViewById<MaterialButton>(R.id.btn_play_now)

        val title = card.title.trim().ifBlank { card.bvid.ifBlank { "新视频" } }
        val ownerName = card.ownerName.trim()
        tvTitle.text = title
        if (ownerName.isNotBlank()) {
            tvOwner.text = ownerName
            tvOwner.visibility = View.VISIBLE
        } else {
            tvOwner.visibility = View.GONE
        }
        ImageLoader.loadInto(ivCover, ImageUrl.cover(card.coverUrl))

        val density = activity.resources.displayMetrics.density
        val screenWidth = activity.resources.displayMetrics.widthPixels
        val marginPx = (24f * density).toInt()
        val cardWidthPx = minOf((448f * density).toInt(), (screenWidth - marginPx * 2).coerceAtLeast((320f * density).toInt()))

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(
            view,
            android.view.ViewGroup.LayoutParams(
                cardWidthPx,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        dialog.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            val lp = win.attributes
            lp.gravity = Gravity.BOTTOM or Gravity.END
            lp.width = cardWidthPx
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            lp.x = marginPx
            lp.y = marginPx
            lp.dimAmount = 0f
            win.attributes = lp
        }

        btnPlayNow.setOnClickListener {
            dismissActivePrompt()
            if (owner === BiliClient.accounts.session) launchRelayPlayback(activity, card, owner)
        }

        dialog.setOnDismissListener {
            countdownRunnable?.let { mainHandler.removeCallbacks(it) }
            countdownRunnable = null
            if (activeDialog === dialog) activeDialog = null
        }

        activeDialog = dialog
        view.alpha = 0f
        view.translationX = 48f * activity.resources.displayMetrics.density
        runCatching { dialog.show() }.onFailure {
            activeDialog = null
            return
        }
        view.animate().alpha(1f).translationX(0f).setDuration(200L).start()
        btnPlayNow.post { btnPlayNow.requestFocus() }

        var remaining = PROMPT_COUNTDOWN_SECONDS
        tvCountdown.text = "${remaining}s"
        val tick =
            object : Runnable {
                override fun run() {
                    if (activeDialog !== dialog || !dialog.isShowing) return
                    remaining -= 1
                    if (remaining <= 0) {
                        dismissActivePrompt()
                        return
                    }
                    tvCountdown.text = "${remaining}s"
                    mainHandler.postDelayed(this, 1_000L)
                }
            }
        countdownRunnable = tick
        mainHandler.postDelayed(tick, 1_000L)
    }

    private fun launchRelayPlayback(activity: Activity, card: VideoCard, owner: AccountSessionStore.Session) {
        val intent =
            Intent(activity, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (card.bvid.isNotBlank()) putExtra(PlayerActivity.EXTRA_BVID, card.bvid)
                card.aid?.takeIf { it > 0L }?.let { putExtra(PlayerActivity.EXTRA_AID, it) }
                card.cid?.takeIf { it > 0L }?.let { putExtra(PlayerActivity.EXTRA_CID, it) }
                putExtra(PlayerActivity.EXTRA_REMOVE_WATCH_LATER_ON_EXIT, true)
                putExtra(PlayerActivity.EXTRA_RELAY_SESSION, owner.nonce)
            }
        activity.startActivity(intent)
    }

    fun addOnRemovedListener(listener: (Long) -> Unit) {
        removeListeners.add(listener)
    }

    fun removeOnRemovedListener(listener: (Long) -> Unit) {
        removeListeners.remove(listener)
    }

    fun isPendingRemoval(aid: Long?): Boolean {
        val safeAid = aid?.takeIf { it > 0L } ?: return false
        val expireAt = pendingRemovalExpireAtMs[safeAid] ?: return false
        if (System.currentTimeMillis() > expireAt) {
            pendingRemovalExpireAtMs.remove(safeAid)
            return false
        }
        return true
    }

    fun removeSingleWatchLaterInBackground(aid: Long, nonce: String?) {
        val owner = BiliClient.accounts.session
        if (aid <= 0L || nonce != owner.nonce || BiliClient.accounts.isGuest || !BiliClient.cookies.hasSessData()) return
        BiliClient.accounts.ifCurrent(owner) {
            pendingRemovalExpireAtMs[aid] = System.currentTimeMillis() + 15_000L
        }
        fun notifyRemoval() {
            mainHandler.post {
                if (owner === BiliClient.accounts.session) removeListeners.forEach { runCatching { it(aid) } }
            }
        }
        notifyRemoval()
        scope.launch(owner) {
            runCatching { BiliApi.toViewDelete(aid) }
                .onSuccess {
                    AppLog.i(TAG, "auto-removed watch-later aid=$aid")
                    notifyRemoval()
                }
                .onFailure { t ->
                    BiliClient.accounts.ifCurrent(owner) { pendingRemovalExpireAtMs.remove(aid) }
                    if (t is CancellationException) throw t
                    AppLog.w(TAG, "auto-remove watch-later failed aid=$aid", t)
                }
        }
    }

    private fun stableKey(bvid: String?, aid: Long?): String? {
        val safeBvid = bvid?.trim().orEmpty()
        if (safeBvid.isNotBlank()) return "bv:$safeBvid"
        val safeAid = aid?.takeIf { it > 0L } ?: return null
        return "av:$safeAid"
    }
}
