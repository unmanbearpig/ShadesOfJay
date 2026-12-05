package com.futo.platformplayer.models

import com.futo.platformplayer.api.media.models.contents.IPlatformContent

/**
 * Snapshot of all subscriptions' title and length filters, keyed by channel url and its alternatives,
 * plus the global filter that applies to every channel. Content must pass both.
 */
class ChannelContentFilters(private val byChannelUrl: Map<String, ContentFilter>, private val global: ContentFilter? = null) {
    val isEmpty: Boolean get() = byChannelUrl.isEmpty() && global == null;

    fun isAllowed(content: IPlatformContent): Boolean {
        if (isEmpty)
            return true;
        return isAllowed(content.author.url, content.name, ContentFilter.durationOf(content));
    }

    fun isAllowed(channelUrl: String, title: String?, durationSec: Long?): Boolean {
        if (global != null && !global.isAllowed(title, durationSec))
            return false;
        val filter = byChannelUrl[channelUrl] ?: return true;
        return filter.isAllowed(title, durationSec);
    }

    fun <T : IPlatformContent> filter(contents: List<T>): List<T> {
        if (isEmpty)
            return contents;
        return contents.filter { isAllowed(it) };
    }

    companion object {
        fun of(subscriptions: Iterable<Subscription>, global: ContentFilter? = null): ChannelContentFilters {
            val map = HashMap<String, ContentFilter>();
            for (sub in subscriptions) {
                val filter = sub.getContentFilter() ?: continue;
                map[sub.channel.url] = filter;
                for (alt in sub.channel.urlAlternatives)
                    map.putIfAbsent(alt, filter);
            }
            return ChannelContentFilters(map, global);
        }
    }
}
