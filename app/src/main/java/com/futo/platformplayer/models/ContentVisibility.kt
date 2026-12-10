package com.futo.platformplayer.models

import com.futo.platformplayer.api.media.models.contents.IPlatformContent

internal class ContentVisibility(
    private val channelFilter: ContentFilter?,
    private val globalFilter: ContentFilter?,
    private val isHiddenAsWatched: (IPlatformContent) -> Boolean = { false }
) {
    enum class HiddenReason { CHANNEL_FILTER, GLOBAL_FILTER, WATCHED }

    fun hiddenReason(content: IPlatformContent): HiddenReason? = when {
        channelFilter?.isAllowed(content) == false -> HiddenReason.CHANNEL_FILTER
        globalFilter?.isAllowed(content) == false -> HiddenReason.GLOBAL_FILTER
        isHiddenAsWatched(content) -> HiddenReason.WATCHED
        else -> null
    }
}
