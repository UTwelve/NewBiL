package blbl.cat3399.feature.bgm

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import blbl.cat3399.R
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.ui.AppToast
import blbl.cat3399.core.ui.DpadGridController
import blbl.cat3399.core.ui.TabContentFocusTarget
import blbl.cat3399.core.ui.TabContentSwitchFocusHost
import blbl.cat3399.core.ui.enableDpadTabFocus
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.core.ui.postIfAttached
import blbl.cat3399.core.ui.requestFocusAdapterPositionReliable
import blbl.cat3399.core.ui.requestFocusSelectedTab
import blbl.cat3399.databinding.FragmentBgmCalendarBinding
import blbl.cat3399.ui.MainActivity
import blbl.cat3399.ui.RefreshKeyHandler
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

class BgmCalendarFragment : Fragment(R.layout.fragment_bgm_calendar), TabContentFocusTarget, RefreshKeyHandler {
    private var binding: FragmentBgmCalendarBinding? = null
    private var controller: DpadGridController? = null
    private var loading: Job? = null
    private var pendingFocus = false
    private var schedule: BgmSource.Schedule? = null
    private var follows = emptyMap<Long, BgmSubject>()
    private var failed = false
    private val cards = BgmCalendarAdapter(
        onSearch = { (activity as? MainActivity)?.searchBangumi(it) },
        onToggle = ::toggleFollow,
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentBgmCalendarBinding.bind(view)
        binding = b
        val recycler = b.grid.recycler
        recycler.layoutManager = GridLayoutManager(requireContext(), spanCount())
        recycler.itemAnimator = null
        recycler.adapter = cards
        controller = DpadGridController(
            recyclerView = recycler,
            callbacks = object : DpadGridController.Callbacks {
                override fun onTopEdge(): Boolean = requestFocusPrimaryItemFromTab()
                override fun onLeftEdge(): Boolean = switchPage(-1)
                override fun onRightEdge() { switchPage(1) }
                override fun canLoadMore() = false
                override fun loadMore() = Unit
            },
            config = DpadGridController.Config(isEnabled = { isResumed && binding === b }, enableCenterLongPressToLongClick = true),
        ).also { it.install() }
        b.grid.root.setOnRefreshListener { load(force = true) }

        val tabs = b.dayTabs
        val today = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7
        val selected = savedInstanceState?.getInt("day", today) ?: today
        resources.getStringArray(R.array.bgm_weekdays).forEachIndexed { index, name ->
            tabs.addTab(tabs.newTab().setText(if (index == today) getString(R.string.bgm_today, name) else name), false)
        }
        tabs.addTab(tabs.newTab().setText(R.string.bgm_follows), false)
        tabs.getTabAt(selected.coerceIn(0, 7))?.select()
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                render()
                recycler.scrollToPosition(0)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) { handleRefreshKey() }
        })
        tabs.enableDpadTabFocus(selectOnFocusProvider = { BiliClient.prefs.tabSwitchFollowsFocus })
        val strip = tabs.getChildAt(0) as ViewGroup
        for (i in 0 until strip.childCount) {
            strip.getChildAt(i).setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (key) {
                    KeyEvent.KEYCODE_DPAD_UP -> parentTabs()?.requestFocusSelectedTab { isResumed } == true
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (cards.itemCount > 0) {
                            recycler.requestFocusAdapterPositionReliable(0, false, { isResumed && binding === b }) {}
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        render()
    }

    private fun spanCount() = BiliClient.prefs.pgcGridSpanCount.coerceIn(1, 6)
    private fun parentTabs() = parentFragment?.view?.findViewById<TabLayout>(R.id.tab_layout)

    private fun switchPage(delta: Int): Boolean {
        val tabs = parentTabs() ?: return false
        val target = tabs.selectedTabPosition + delta
        if (target !in 0 until tabs.tabCount) return false
        tabs.getTabAt(target)?.select()
        tabs.postIfAttached {
            (parentFragment as? TabContentSwitchFocusHost)?.requestFocusCurrentPagePrimaryItemFromContentSwitch()
        }
        return true
    }

    override fun requestFocusPrimaryItemFromTab(): Boolean {
        val b = binding
        if (!isResumed || b == null) {
            pendingFocus = true
            return true
        }
        pendingFocus = false
        return b.dayTabs.requestFocusSelectedTab { isResumed && binding === b }
    }

    override fun requestFocusPrimaryItemFromContentSwitch() = requestFocusPrimaryItemFromTab()

    override fun onResume() {
        super.onResume()
        (binding?.grid?.recycler?.layoutManager as? GridLayoutManager)?.spanCount = spanCount()
        if (pendingFocus) requestFocusPrimaryItemFromTab()
        load(force = false)
    }

    override fun handleRefreshKey(): Boolean {
        if (!isResumed || binding == null) return false
        load(force = true)
        return true
    }

    private fun load(force: Boolean) {
        val b = binding ?: return
        if (loading?.isActive == true) return
        val context = requireContext().applicationContext
        loading = viewLifecycleOwner.lifecycleScope.launch {
            try {
                follows = BgmSource.follows(context)
                if (!force || schedule == null) schedule = BgmSource.initial(schedule, BgmSource.cached(context))
                failed = false
                render()
                if (!force && schedule?.isFresh() == true) return@launch
                b.grid.root.isRefreshing = true
                schedule = BgmSource.refresh(context, schedule)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                if (binding === b) {
                    b.grid.root.isRefreshing = false
                    render()
                }
            }
        }
    }

    private fun toggleFollow(item: BgmSubject) {
        if (item.id !in follows) {
            setFollowed(item, true)
            return
        }
        AppPopup.confirm(
            context = requireContext(),
            title = item.title,
            message = getString(R.string.bgm_remove_confirm),
            onPositive = { if (isResumed) setFollowed(item, false) },
        )
    }

    private fun setFollowed(item: BgmSubject, add: Boolean) {
        BgmSource.setFollowed(requireContext(), item, add)
        follows = if (add) follows + (item.id to item) else follows - item.id
        AppToast.show(requireContext(), getString(if (add) R.string.bgm_added else R.string.bgm_removed))
        render()
    }

    private fun render() {
        val b = binding ?: return
        val day = b.dayTabs.selectedTabPosition + 1
        val all = schedule?.entries.orEmpty()
        val list = if (day == 8) {
            val current = all.associateBy { it.id }
            follows.values.map { current[it.id] ?: it }.sortedWith(compareBy({ it.day }, { it.title }))
        } else {
            all.filter { it.day == day }
        }
        if (list.isEmpty() && isResumed && b.grid.recycler.hasFocus()) requestFocusPrimaryItemFromTab()
        cards.submit(list, follows.keys)
        b.empty.isVisible = list.isEmpty()
        b.empty.setText(when {
            day == 8 -> R.string.bgm_empty_saved
            schedule != null -> R.string.bgm_empty_day
            failed -> R.string.bgm_unavailable
            else -> R.string.bgm_loading
        })
        b.status.text = buildList {
            schedule?.let {
                val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.updated))
                val label = when (it.origin) {
                    BgmSource.Origin.BUNDLED -> R.string.bgm_bundled
                    BgmSource.Origin.BACKUP -> R.string.bgm_backup
                    BgmSource.Origin.OFFICIAL -> R.string.bgm_cached
                }
                add(getString(label, stamp))
                if (failed) add(getString(R.string.bgm_refresh_failed))
            }
            add(getString(R.string.bgm_hint))
        }.joinToString(" · ")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding?.let { outState.putInt("day", it.dayTabs.selectedTabPosition) }
    }

    override fun onDestroyView() {
        controller?.release()
        controller = null
        binding?.grid?.recycler?.adapter = null
        binding = null
        loading = null
        pendingFocus = false
        super.onDestroyView()
    }
}
