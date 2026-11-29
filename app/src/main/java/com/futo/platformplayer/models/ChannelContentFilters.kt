package com.futo.platformplayer.models

import com.futo.platformplayer.api.media.models.contents.IPlatformContent

/** Snapshot of all subscriptions' title and length filters, keyed by channel url and its alternatives. */
class ChannelContentFilters(private val byChannelUrl: Map<String, ContentFilter>) {
    val isEmpty: Boolean get() = byChannelUrl.isEmpty();

    fun isAllowed(content: IPlatformContent): Boolean {
        if (byChannelUrl.isEmpty())
            return true;
        val filter = byChannelUrl[content.author.url] ?: return true;
        return filter.isAllowed(content);
    }

    fun <T : IPlatformContent> filter(contents: List<T>): List<T> {
        if (byChannelUrl.isEmpty())
            return contents;
        return contents.filter { isAllowed(it) };
    }

    companion object {
        fun of(subscriptions: Iterable<Subscription>): ChannelContentFilters {
            val map = HashMap<String, ContentFilter>();
            for (sub in subscriptions) {
                val filter = sub.getContentFilter() ?: continue;
                map[sub.channel.url] = filter;
                for (alt in sub.channel.urlAlternatives)
                    map.putIfAbsent(alt, filter);
            }
            return ChannelContentFilters(map);
        }
    }
}
