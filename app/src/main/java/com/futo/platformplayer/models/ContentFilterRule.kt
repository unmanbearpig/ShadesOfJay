package com.futo.platformplayer.models

import com.futo.platformplayer.api.media.models.contents.IPlatformContent
import com.futo.platformplayer.api.media.models.video.IPlatformVideo

/**
 * A regex rule matched against content titles of a subscribed channel.
 *
 * - [Mode.BLACKLIST] rules hide content whose title matches.
 * - [Mode.WHITELIST] rules, when at least one exists, hide content whose title matches none of them.
 *
 * Blacklist rules win over whitelist rules.
 */
@kotlinx.serialization.Serializable
data class ContentFilterRule(
    val pattern: String,
    val mode: Mode = Mode.BLACKLIST,
    val caseSensitive: Boolean = false
) {
    @kotlinx.serialization.Serializable
    enum class Mode { BLACKLIST, WHITELIST }

    /** Compiled regex, or null when the pattern is empty or invalid. */
    fun toRegexOrNull(): Regex? = compile(pattern, caseSensitive).getOrNull();

    companion object {
        fun compile(pattern: String, caseSensitive: Boolean): Result<Regex> {
            if (pattern.isEmpty())
                return Result.failure(IllegalArgumentException("Pattern is empty"));
            return try {
                Result.success(if (caseSensitive) Regex(pattern) else Regex(pattern, RegexOption.IGNORE_CASE));
            } catch (ex: Throwable) {
                Result.failure(ex);
            }
        }
    }
}

/**
 * Compiled form of a channel's filter rules plus its length limits. Invalid rules are ignored.
 * [minDurationSec] / [maxDurationSec] of 0 mean no limit. Content without a known length
 * (posts, upcoming or live streams reporting 0) is never hidden by the length limits.
 */
class ContentFilter(rules: List<ContentFilterRule>, val minDurationSec: Long = 0, val maxDurationSec: Long = 0) {
    private val blacklist: List<Regex> = rules.filter { it.mode == ContentFilterRule.Mode.BLACKLIST }.mapNotNull { it.toRegexOrNull() };
    private val whitelist: List<Regex> = rules.filter { it.mode == ContentFilterRule.Mode.WHITELIST }.mapNotNull { it.toRegexOrNull() };

    val isEmpty: Boolean get() = blacklist.isEmpty() && whitelist.isEmpty() && minDurationSec <= 0 && maxDurationSec <= 0;

    fun isAllowed(content: IPlatformContent): Boolean = isAllowed(content.name, durationOf(content));

    fun isAllowed(title: String?, durationSec: Long? = null): Boolean {
        if (!isLengthAllowed(durationSec))
            return false;
        val t = title ?: "";
        if (whitelist.isNotEmpty() && whitelist.none { it.containsMatchIn(t) })
            return false;
        if (blacklist.any { it.containsMatchIn(t) })
            return false;
        return true;
    }

    fun isLengthAllowed(durationSec: Long?): Boolean {
        if (durationSec == null || durationSec <= 0)
            return true;
        if (minDurationSec > 0 && durationSec < minDurationSec)
            return false;
        if (maxDurationSec > 0 && durationSec > maxDurationSec)
            return false;
        return true;
    }

    companion object {
        /** Returns null when no rule or limit is usable, so callers can skip filtering cheaply. */
        fun of(rules: List<ContentFilterRule>, minDurationSec: Long = 0, maxDurationSec: Long = 0): ContentFilter? {
            if (rules.isEmpty() && minDurationSec <= 0 && maxDurationSec <= 0)
                return null;
            val filter = ContentFilter(rules, minDurationSec, maxDurationSec);
            return if (filter.isEmpty) null else filter;
        }

        /** Length in seconds, or null when unknown. */
        fun durationOf(content: IPlatformContent): Long? =
            (content as? IPlatformVideo)?.duration?.takeIf { it > 0 };

        /**
         * Parses a length limit: empty means no limit (0), a plain number is minutes,
         * otherwise m:ss or h:mm:ss.
         */
        fun parseDuration(text: String): Result<Long> {
            val t = text.trim();
            if (t.isEmpty())
                return Result.success(0);
            val parts = t.split(":");
            if (parts.size > 3 || parts.any { p -> p.isEmpty() || p.any { !it.isDigit() } || p.length > 6 })
                return Result.failure(IllegalArgumentException("Invalid length: $t"));
            val nums = parts.map { it.toLong() };
            if (nums.size == 1)
                return Result.success(nums[0] * 60);
            if (nums.drop(1).any { it >= 60 })
                return Result.failure(IllegalArgumentException("Invalid length: $t"));
            return Result.success(nums.fold(0L) { acc, n -> acc * 60 + n });
        }

        fun formatDuration(seconds: Long): String {
            if (seconds <= 0) return "";
            val h = seconds / 3600;
            val m = (seconds % 3600) / 60;
            val s = seconds % 60;
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s);
        }
    }
}
