/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.dailymotion.DailymotionApi

/**
 * The one switch for adult content, on unless the viewer turns it off. While on, YouTube's
 * Restricted Mode is used, age restricted videos do not open and Dailymotion leaves out videos
 * marked explicit.
 */
object SafeSearch {
    @JvmStatic
    fun isOn(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
        .getBoolean(context.getString(R.string.safe_search_key), true)

    /** Passes the setting on to the sources. Call at start and whenever it changes. */
    @JvmStatic
    fun apply(context: Context, downloader: DownloaderImpl) {
        val on = isOn(context)
        DailymotionApi.familyFilter = on
        downloader.updateYoutubeRestrictedModeCookies(on)
    }
}
