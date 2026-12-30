package blbl.cat3399.feature.live

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.R
import blbl.cat3399.core.image.ImageLoader
import blbl.cat3399.core.image.ImageUrl
import blbl.cat3399.core.model.LiveRoomCard
import blbl.cat3399.core.ui.CardMotionEffects
import blbl.cat3399.core.ui.cloneInUserScale
import blbl.cat3399.core.util.Format
import blbl.cat3399.databinding.ItemLiveCardBinding

internal data class LivePreview(val url: String, val fallback: String? = null)

internal fun LiveRoomCard.preview(useKeyframe: Boolean): LivePreview {
    val frame = keyframe?.trim()
    if (!useKeyframe || !isLive || frame.isNullOrBlank() || frame == coverUrl) return LivePreview(coverUrl)
    return LivePreview(frame, coverUrl.takeIf { it.isNotBlank() })
}

internal fun List<LiveRoomCard>.positionOfRoom(roomId: Long, hint: Int): Int =
    if (getOrNull(hint)?.roomId == roomId) hint else indexOfFirst { it.roomId == roomId }

class LiveRoomAdapter(
    private val ranked: Boolean = false,
    private val onClick: (position: Int, room: LiveRoomCard) -> Unit,
) : RecyclerView.Adapter<LiveRoomAdapter.Vh>() {
    private val items = ArrayList<LiveRoomCard>()
    private object PreviewChanged

    var useKeyframe: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PreviewChanged)
        }

    init {
        setHasStableIds(true)
    }

    fun invalidateSizing() {
        if (itemCount <= 0) return
        notifyItemRangeChanged(0, itemCount)
    }

    fun submit(list: List<LiveRoomCard>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun append(list: List<LiveRoomCard>) {
        if (list.isEmpty()) return
        val start = items.size
        items.addAll(list)
        notifyItemRangeInserted(start, list.size)
    }

    override fun getItemId(position: Int): Long = items[position].roomId

    fun positionOfRoom(roomId: Long, hint: Int): Int = items.positionOfRoom(roomId, hint)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Vh {
        val binding =
            ItemLiveCardBinding.inflate(
                LayoutInflater.from(parent.context).cloneInUserScale(parent.context),
                parent,
                false,
            )
        return Vh(binding)
    }

    override fun onBindViewHolder(holder: Vh, position: Int) =
        holder.bind(items[position], if (ranked) position + 1 else null, useKeyframe, onClick)

    override fun onBindViewHolder(holder: Vh, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === PreviewChanged }) {
            holder.bindPreview(items[position], useKeyframe)
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun onViewDetachedFromWindow(holder: Vh) {
        holder.resetCoverMotion()
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewRecycled(holder: Vh) {
        holder.recycle()
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = items.size

    class Vh(private val binding: ItemLiveCardBinding) : RecyclerView.ViewHolder(binding.root) {
        init {
            CardMotionEffects.bindFocusCoverMotion(binding.root, binding.ivCover, enableZoom = true)
        }

        fun resetCoverMotion() {
            CardMotionEffects.resetFocusCoverMotion(binding.ivCover)
        }

        fun recycle() {
            resetCoverMotion()
            ImageLoader.loadInto(binding.ivCover, null)
        }

        fun bindPreview(item: LiveRoomCard, useKeyframe: Boolean) {
            val preview = item.preview(useKeyframe)
            ImageLoader.loadInto(binding.ivCover, ImageUrl.cover(preview.url), fallbackUrl = preview.fallback?.let(ImageUrl::cover))
        }

        fun bind(item: LiveRoomCard, rank: Int?, useKeyframe: Boolean, onClick: (position: Int, room: LiveRoomCard) -> Unit) {
            binding.tvTitle.text = item.title
            binding.tvSubtitle.text =
                buildString {
                    if (item.uname.isNotBlank()) append(item.uname)
                    val area = item.areaName ?: item.parentAreaName
                    if (!area.isNullOrBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(area)
                    }
                    if (!item.isLive) {
                        if (isNotEmpty()) append(" · ")
                        append("未开播")
                    }
                }
            binding.tvOnline.text = when {
                !item.isLive -> "-"
                rank != null -> "人气 ${Format.count(item.online)}"
                else -> Format.count(item.online)
            }
            binding.tvBadge.text = if (rank != null) "第 $rank 名" else "LIVE"
            binding.tvBadge.visibility = if (item.isLive) View.VISIBLE else View.GONE
            bindPreview(item, useKeyframe)

            applyStatsOverlayTranslation()

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnClickListener
                onClick(pos, item)
            }
        }

        private fun applyStatsOverlayTranslation() {
            binding.llStats.translationY = 0f
        }
    }
}
