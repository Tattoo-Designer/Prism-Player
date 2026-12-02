package org.schabi.newpipe.local.feed.item

import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.xwray.groupie.viewbinding.BindableItem
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.databinding.FeedShortsShelfBinding
import org.schabi.newpipe.util.image.CoilHelper

/** One compact row of Shorts thumbnails shown inside the Feed; opens the full-screen pager. */
class ShortsShelfItem(
    private val shorts: List<StreamEntity>,
    private val open: (String?) -> Unit
) : BindableItem<FeedShortsShelfBinding>() {

    override fun getLayout() = R.layout.feed_shorts_shelf

    override fun initializeViewBinding(view: View) = FeedShortsShelfBinding.bind(view)

    override fun getId() = Long.MIN_VALUE + 7

    override fun bind(binding: FeedShortsShelfBinding, position: Int) {
        val context = binding.root.context
        val density = context.resources.displayMetrics.density
        binding.shortsHeader.setOnClickListener { open(null) }
        binding.shortsRow.removeAllViews()
        for (short in shorts.take(4)) {
            val image = ImageView(context)
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            image.clipToOutline = true
            image.setBackgroundResource(R.drawable.vita_glass_row)
            val params = LinearLayout.LayoutParams(0, (170 * density).toInt(), 1f)
            params.setMargins((4 * density).toInt(), 0, (4 * density).toInt(), 0)
            binding.shortsRow.addView(image, params)
            CoilHelper.loadThumbnail(image, short.thumbnailUrl)
            image.setOnClickListener { open(short.url) }
        }
    }
}
