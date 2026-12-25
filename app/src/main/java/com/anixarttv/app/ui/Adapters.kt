package com.anixarttv.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.anixarttv.app.R
import com.anixarttv.app.data.CollectionItem
import com.anixarttv.app.data.Episode
import com.anixarttv.app.data.Release
import com.anixarttv.app.data.WatchProgress
import com.anixarttv.app.databinding.ItemChipBinding
import com.anixarttv.app.databinding.ItemCollectionCardBinding
import com.anixarttv.app.databinding.ItemEpisodeBinding
import com.anixarttv.app.databinding.ItemReleaseCardBinding

private val focusInterpolator = DecelerateInterpolator()

fun attachTvFocusScale(view: View, scaleFocused: Float = 1.06f) {
    view.setOnFocusChangeListener { v, hasFocus ->
        val target = if (hasFocus) scaleFocused else 1.0f
        v.animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(130L)
            .setInterpolator(focusInterpolator)
            .start()
        v.translationZ = if (hasFocus) 12f else 0f
    }
}

class ReleaseAdapter(
    private val horizontalWidthDp: Int = 0,
    private val onClick: (Release) -> Unit
) : RecyclerView.Adapter<ReleaseAdapter.VH>() {

    private var items: List<Release> = emptyList()

    fun submitList(newItems: List<Release>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemReleaseCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        if (horizontalWidthDp > 0) {
            val d = parent.resources.displayMetrics.density
            val lp = binding.root.layoutParams
            lp.width = (horizontalWidthDp * d).toInt()
            lp.height = (224 * d).toInt()
            binding.root.layoutParams = lp
        }
        attachTvFocusScale(binding.root)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val b = holder.binding
        b.txtCardTitle.text = item.displayTitle()
        b.txtCardSubtitle.text = listOfNotNull(
            item.year?.takeIf { it.isNotBlank() },
            item.category?.name?.takeIf { it.isNotBlank() }
        ).joinToString(" • ")

        val rating = item.ratingText()
        if (rating.isNotEmpty()) {
            b.txtCardRating.visibility = View.VISIBLE
            b.txtCardRating.text = "★ $rating"
        } else {
            b.txtCardRating.visibility = View.GONE
        }

        val ep = item.episodesText()
        if (ep.isNotEmpty()) {
            b.txtCardBadge.visibility = View.VISIBLE
            b.txtCardBadge.text = ep
        } else {
            b.txtCardBadge.visibility = View.GONE
        }

        val url = item.posterUrl()
        if (url.isNotEmpty()) {
            b.imgPoster.load(url) {
                placeholder(R.drawable.poster_placeholder)
                error(R.drawable.poster_placeholder)
                crossfade(140)
            }
        } else {
            b.imgPoster.setImageResource(R.drawable.poster_placeholder)
        }

        b.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemReleaseCardBinding) : RecyclerView.ViewHolder(binding.root)
}

class ContinueAdapter(
    private val onClick: (WatchProgress) -> Unit
) : RecyclerView.Adapter<ContinueAdapter.VH>() {

    private var items: List<WatchProgress> = emptyList()

    fun submitList(newItems: List<WatchProgress>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemReleaseCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        val d = parent.resources.displayMetrics.density
        val lp = binding.root.layoutParams
        lp.width = (156 * d).toInt()
        lp.height = (224 * d).toInt()
        binding.root.layoutParams = lp
        attachTvFocusScale(binding.root)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val b = holder.binding
        b.txtCardTitle.text = item.releaseTitle
        val pct = if (item.durationMs > 0) ((item.currentTimeMs * 100L) / item.durationMs).toInt().coerceIn(0, 100) else 0
        b.txtCardSubtitle.text = "${item.typeName} • $pct%"

        b.txtCardRating.visibility = View.GONE
        b.txtCardBadge.visibility = View.VISIBLE
        b.txtCardBadge.text = "${item.position} сер."

        if (item.releaseImage.isNotBlank()) {
            b.imgPoster.load(item.releaseImage) {
                placeholder(R.drawable.poster_placeholder)
                error(R.drawable.poster_placeholder)
                crossfade(140)
            }
        } else {
            b.imgPoster.setImageResource(R.drawable.poster_placeholder)
        }

        b.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemReleaseCardBinding) : RecyclerView.ViewHolder(binding.root)
}

class CollectionAdapter(
    private val onClick: (CollectionItem) -> Unit
) : RecyclerView.Adapter<CollectionAdapter.VH>() {

    private var items: List<CollectionItem> = emptyList()

    fun submitList(newItems: List<CollectionItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemCollectionCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        attachTvFocusScale(binding.root, 1.04f)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val b = holder.binding
        b.txtCollectionTitle.text = item.title?.takeIf { it.isNotBlank() } ?: "Коллекция"
        b.txtCollectionMeta.text = "${item.releaseCount} релизов"

        val cover = item.image.orEmpty()
        if (cover.isNotBlank()) {
            b.imgCollectionCover.load(cover) {
                placeholder(R.drawable.poster_placeholder)
                error(R.drawable.poster_placeholder)
                crossfade(140)
            }
        } else {
            b.imgCollectionCover.setImageResource(R.drawable.poster_placeholder)
        }

        b.root.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemCollectionCardBinding) : RecyclerView.ViewHolder(binding.root)
}

data class ChipItem(
    val id: Long,
    val label: String
)

class SimpleChipAdapter(
    private val onSelect: (ChipItem, Int) -> Unit
) : RecyclerView.Adapter<SimpleChipAdapter.VH>() {

    private var items: List<ChipItem> = emptyList()
    private var selectedIndex: Int = 0

    fun submitList(newItems: List<ChipItem>, selected: Int = 0) {
        items = newItems
        selectedIndex = selected.coerceIn(0, (newItems.size - 1).coerceAtLeast(0))
        notifyDataSetChanged()
    }

    fun setSelectedIndex(index: Int) {
        val old = selectedIndex
        selectedIndex = index
        if (old in items.indices) notifyItemChanged(old)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemChipBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        attachTvFocusScale(binding.root, 1.05f)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.binding.txtChip.text = item.label
        holder.binding.txtChip.isSelected = (position == selectedIndex)
        holder.binding.txtChip.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                setSelectedIndex(pos)
                onSelect(items[pos], pos)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemChipBinding) : RecyclerView.ViewHolder(binding.root)
}

class EpisodeAdapter(
    private val matchParentWidth: Boolean = true,
    private val onClick: (Episode, Int) -> Unit,
    private val onLongClick: ((Episode, Int) -> Unit)? = null
) : RecyclerView.Adapter<EpisodeAdapter.VH>() {

    private var items: List<Episode> = emptyList()
    private var activeIndex: Int = -1

    fun submitList(newItems: List<Episode>, activeIdx: Int = -1) {
        items = newItems
        activeIndex = activeIdx
        notifyDataSetChanged()
    }

    fun setActiveIndex(idx: Int) {
        val old = activeIndex
        activeIndex = idx
        if (old in items.indices) notifyItemChanged(old)
        if (idx in items.indices) notifyItemChanged(idx)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemEpisodeBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        if (matchParentWidth) {
            val lp = binding.root.layoutParams
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            binding.root.layoutParams = lp
        }
        attachTvFocusScale(binding.root, 1.04f)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ep = items[position]
        val b = holder.binding
        b.txtEpisodeTitle.text = ep.displayName()
        b.root.isSelected = (position == activeIndex) || ep.isWatched

        when {
            ep.isWatched -> {
                b.txtEpisodeBadge.visibility = View.VISIBLE
                b.txtEpisodeBadge.text = "✓"
            }
            ep.isFiller -> {
                b.txtEpisodeBadge.visibility = View.VISIBLE
                b.txtEpisodeBadge.text = "F"
            }
            else -> b.txtEpisodeBadge.visibility = View.GONE
        }

        b.root.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onClick(items[pos], pos)
        }
        b.root.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && onLongClick != null) {
                onLongClick.invoke(items[pos], pos)
                true
            } else {
                false
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemEpisodeBinding) : RecyclerView.ViewHolder(binding.root)
}
