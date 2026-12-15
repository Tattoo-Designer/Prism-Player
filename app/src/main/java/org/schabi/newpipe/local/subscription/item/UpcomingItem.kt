package org.schabi.newpipe.local.subscription.item

import android.text.format.DateUtils
import android.view.View
import com.xwray.groupie.viewbinding.BindableItem
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.ListUpcomingItemBinding
import org.schabi.newpipe.util.UpcomingStreams

/** One scheduled stream: title, then channel and start time. */
class UpcomingItem(
    private val upcoming: UpcomingStreams.Upcoming,
    private val open: () -> Unit
) : BindableItem<ListUpcomingItemBinding>() {

    override fun getLayout() = R.layout.list_upcoming_item

    override fun initializeViewBinding(view: View) = ListUpcomingItemBinding.bind(view)

    override fun bind(binding: ListUpcomingItemBinding, position: Int) {
        val context = binding.root.context
        val start = if (upcoming.start > 0) {
            DateUtils.getRelativeDateTimeString(
                context,
                upcoming.start,
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.WEEK_IN_MILLIS,
                0
            ).toString()
        } else {
            "time not known"
        }
        binding.upcomingTitle.text = upcoming.title
        binding.upcomingInfo.text = "${upcoming.channel} · $start"
        binding.root.setOnClickListener { open() }
    }
}
