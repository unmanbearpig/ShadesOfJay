package com.futo.platformplayer.stores

import com.futo.platformplayer.models.ContentFilter
import com.futo.platformplayer.models.ContentFilterRule
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Title rules and length limits applied to every channel in the subscriptions feed, on top of per-channel filters. */
@kotlinx.serialization.Serializable
class GlobalContentFilterStorage : FragmentedStorageFileJson() {
    //Always assign a new list when changing rules, the compiled filter is cached by list identity.
    var rules: List<ContentFilterRule> = listOf();
    //0 means no limit.
    var minDurationSeconds: Long = 0;
    var maxDurationSeconds: Long = 0;

    @kotlinx.serialization.Transient
    private var _compiledSource: List<ContentFilterRule>? = null;
    @kotlinx.serialization.Transient
    private var _compiledMin: Long = 0;
    @kotlinx.serialization.Transient
    private var _compiledMax: Long = 0;
    @kotlinx.serialization.Transient
    private var _compiled: ContentFilter? = null;

    val filterCount: Int get() =
        rules.size + (if (minDurationSeconds > 0) 1 else 0) + (if (maxDurationSeconds > 0) 1 else 0);

    /** Compiled filter, or null when no usable rule or limit is set. */
    fun getContentFilter(): ContentFilter? = synchronized(this) {
        val r = rules;
        val min = minDurationSeconds;
        val max = maxDurationSeconds;
        if (_compiledSource !== r || _compiledMin != min || _compiledMax != max) {
            _compiled = ContentFilter.of(r, min, max);
            _compiledSource = r;
            _compiledMin = min;
            _compiledMax = max;
        }
        _compiled;
    }

    override fun encode(): String {
        return Json.encodeToString(this);
    }
}
