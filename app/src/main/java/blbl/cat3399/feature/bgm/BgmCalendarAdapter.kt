package blbl.cat3399.feature.bgm

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.R
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.ui.CardMotionEffects
import blbl.cat3399.core.ui.cloneInUserScale
import blbl.cat3399.databinding.ItemBangumiFollowBinding

internal class BgmCalendarAdapter(
    private val onSearch: (String) -> Unit,
    private val onToggle: (BgmSubject) -> Unit,
) : RecyclerView.Adapter<BgmCalendarAdapter.Holder>() {
    private var items = emptyList<BgmSubject>()
    private var followed = emptySet<Long>()

    init {
        setHasStableIds(true)
    }

    fun submit(list: List<BgmSubject>, ids: Set<Long>) {
        if (list == items && ids == followed) return
        items = list
        followed = ids
        notifyDataSetChanged()
    }

    override fun getItemId(position: Int): Long = items[position].id
    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val inflater = LayoutInflater.from(parent.context).cloneInUserScale(parent.context)
        return Holder(ItemBangumiFollowBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        with(holder.binding) {
            val context = root.context
            tvTitle.text = item.title
            tvAccessBadgeText.isVisible = item.id in followed
            tvAccessBadgeText.setText(R.string.bgm_followed)
            val day = context.resources.getStringArray(R.array.bgm_weekdays)[item.day - 1]
            tvSubtitle.text = item.score?.let { context.getString(R.string.bgm_score, day, it) } ?: day
            tvCoverFallback.text = item.title
            tvCoverFallback.isVisible = item.cover == null
            val app = context.applicationContext
            ImageLoader.loadInto(
                ivCover, item.cover,
                onLoadFailed = { tvCoverFallback.isVisible = true },
                fetchBytes = { BgmSource.cover(app, it) },
            )
            root.setOnClickListener { onSearch(item.title) }
            root.setOnLongClickListener {
                onToggle(item)
                true
            }
        }
    }

    override fun onViewDetachedFromWindow(holder: Holder) {
        CardMotionEffects.resetFocusCoverMotion(holder.binding.ivCover)
    }

    override fun onViewRecycled(holder: Holder) {
        ImageLoader.loadInto(holder.binding.ivCover, null)
    }

    class Holder(val binding: ItemBangumiFollowBinding) : RecyclerView.ViewHolder(binding.root) {
        init {
            CardMotionEffects.bindFocusCoverMotion(binding.root, binding.ivCover, enableZoom = false)
        }
    }
}
