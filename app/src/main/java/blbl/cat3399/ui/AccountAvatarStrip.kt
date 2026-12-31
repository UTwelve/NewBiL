package blbl.cat3399.ui

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import blbl.cat3399.R
import blbl.cat3399.core.account.AccountSessionStore.AccountSummary
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.image.ImageUrl
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.net.await
import blbl.cat3399.databinding.DialogUserInfoBinding
import blbl.cat3399.databinding.ItemAccountSwitchRowBinding
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException

internal class AccountAvatarStrip(
    private val ui: DialogUserInfoBinding,
    private val onSwitch: (AccountSummary?) -> Unit,
    private val onAdd: () -> Unit,
) {
    private val list = ui.accountList
    private val inflater = LayoutInflater.from(list.context).cloneInContext(list.context)
    private val accounts = mutableMapOf<String, ItemAccountSwitchRowBinding>()

    fun show(profile: Boolean) {
        clear()
        val guest = BiliClient.accounts.isGuest
        val guestRow = newRow()
        guestRow.icon.setImageResource(R.drawable.ic_account_guest)
        guestRow.root.contentDescription = list.context.getString(if (guest) R.string.guest_current else R.string.action_switch_guest)
        guestRow.root.setOnClickListener { onSwitch(null) }
        markCurrent(guestRow, guest)

        var target = guestRow.root
        for (account in BiliClient.accounts.accounts()) {
            val row = newRow()
            accounts[account.id] = row
            bindAccount(row, account, current = profile && account.isActive)
            if (!guest && (account.isActive || accounts.size == 1)) target = row.root
        }
        val add = newRow()
        add.icon.setImageResource(R.drawable.ic_account_add)
        add.root.contentDescription = list.context.getString(R.string.account_add_qr)
        add.root.setOnClickListener { onAdd() }
        ui.accountSwitchPanel.visibility = View.VISIBLE
        ui.accountSwitchPanel.scrollTo(0, 0)
        rememberFocus(target)
        if (!target.requestFocus()) target.post { if (target.isShown && !list.hasFocus()) target.requestFocus() }
    }

    // The first profile fetch after QR login can supply a previously missing name/photo.
    // Update in place so the response never moves focus away from another account or “+”.
    fun updateCurrent(account: AccountSummary) {
        val row = accounts.getOrPut(account.id) { newRow(index = 1) }
        bindAccount(row, account, current = true)
    }

    fun clear() {
        ImageLoader.loadInto(ui.ivAvatar, null)
        ui.profileInitial.visibility = View.GONE
        accounts.values.forEach { ImageLoader.loadInto(it.avatar, null) }
        accounts.clear()
        list.removeAllViews()
    }

    private fun bindAccount(row: ItemAccountSwitchRowBinding, account: AccountSummary, current: Boolean) {
        val number = list.indexOfChild(row.root)
        val nickname = account.name.trim().takeUnless { it.isBlank() || it == "UID ${account.mid}" }
        val label = nickname ?: list.context.getString(R.string.account_number_fmt, number)
        row.root.contentDescription = list.context.getString(if (current) R.string.account_current_fmt else R.string.account_switch_fmt, label)
        row.root.setOnClickListener { onSwitch(account) }
        markCurrent(row, current)
        loadAccountAvatar(row.avatar, row.initial, account.avatarUrl, nickname, number)
    }

    private fun markCurrent(row: ItemAccountSwitchRowBinding, current: Boolean) {
        row.root.isSelected = current
        row.currentBadge.visibility = if (current) View.VISIBLE else View.GONE
    }

    private fun newRow(index: Int = list.childCount): ItemAccountSwitchRowBinding {
        val row = ItemAccountSwitchRowBinding.inflate(inflater, list, false)
        val view = row.root
        view.id = View.generateViewId()
        view.setOnFocusChangeListener { v, focused -> if (focused) rememberFocus(v) }
        view.setOnKeyListener { v, key, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val forward = (key == KeyEvent.KEYCODE_DPAD_RIGHT) != (list.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                    val next = list.indexOfChild(v) + if (forward) 1 else -1
                    list.getChildAt(next)?.requestFocus()
                }
                KeyEvent.KEYCODE_DPAD_UP -> if (ui.profileStatsRow.isShown) ui.btnFollowing.requestFocus()
                KeyEvent.KEYCODE_DPAD_DOWN -> if (ui.btnLogout.isShown) ui.btnLogout.requestFocus()
                else -> return@setOnKeyListener false
            }
            true
        }
        list.addView(view, index)
        return row
    }

    private fun rememberFocus(view: View) {
        ui.btnFollowing.nextFocusDownId = view.id
        ui.btnFollower.nextFocusDownId = view.id
        ui.btnLogout.nextFocusUpId = view.id
    }
}

// Saved URLs may come from a backup. Fetch only public avatar images, without the
// active account's cookies or any query parameters; never log a failed request URL.
internal fun loadAccountAvatar(view: ImageView, initial: TextView, url: String?, name: String?, number: Int = 1) {
    val image = ImageUrl.avatar(url)?.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            (it.host.endsWith(".hdslb.com") || it.host.endsWith(".biliimg.com")) && it.encodedPath.startsWith("/bfs/")
    }?.newBuilder()?.query(null)?.fragment(null)?.build()
    initial.text = name?.trim()?.takeIf { it.isNotEmpty() }?.let { it.substring(0, it.offsetByCodePoints(0, 1)) } ?: number.toString()
    initial.visibility = if (image == null) View.VISIBLE else View.GONE
    view.visibility = if (image == null) View.GONE else View.VISIBLE
    ImageLoader.loadInto(
        view,
        image?.toString(),
        onLoadFailed = {
            view.visibility = View.GONE
            initial.visibility = View.VISIBLE
        },
        fetchBytes = { source ->
            try {
                val request = Request.Builder().url(source).build()
                BiliClient.appCdnOkHttp.newCall(request).await().use { response ->
                    if (response.isSuccessful) response.body?.bytes() ?: ByteArray(0) else ByteArray(0)
                }
            } catch (_: IOException) {
                ByteArray(0)
            }
        },
    )
}
