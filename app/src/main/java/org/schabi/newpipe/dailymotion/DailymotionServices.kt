/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.dailymotion

import org.schabi.newpipe.extractor.StreamingService

object DailymotionServices {
    private val dailymotion by lazy { DailymotionService() }

    /**
     * ServiceList.all() of NewPipeExtractor returns through this method; the call is written
     * into its bytecode when the app is built (DailymotionRegistrationPlugin in buildSrc).
     */
    @JvmStatic
    fun append(services: List<StreamingService>): List<StreamingService> = services + dailymotion
}
