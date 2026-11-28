package com.futo.platformplayer.models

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

/** Compiled form of a channel's filter rules. Invalid rules are ignored. */
class ContentFilter(rules: List<ContentFilterRule>) {
    private val blacklist: List<Regex> = rules.filter { it.mode == ContentFilterRule.Mode.BLACKLIST }.mapNotNull { it.toRegexOrNull() };
    private val whitelist: List<Regex> = rules.filter { it.mode == ContentFilterRule.Mode.WHITELIST }.mapNotNull { it.toRegexOrNull() };

    val isEmpty: Boolean get() = blacklist.isEmpty() && whitelist.isEmpty();

    fun isAllowed(title: String?): Boolean {
        val t = title ?: "";
        if (whitelist.isNotEmpty() && whitelist.none { it.containsMatchIn(t) })
            return false;
        if (blacklist.any { it.containsMatchIn(t) })
            return false;
        return true;
    }

    companion object {
        /** Returns null when no rule is usable, so callers can skip filtering cheaply. */
        fun of(rules: List<ContentFilterRule>): ContentFilter? {
            if (rules.isEmpty())
                return null;
            val filter = ContentFilter(rules);
            return if (filter.isEmpty) null else filter;
        }
    }
}
