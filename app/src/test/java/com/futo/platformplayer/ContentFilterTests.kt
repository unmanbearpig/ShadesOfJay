package com.futo.platformplayer

import com.futo.platformplayer.api.media.PlatformID
import com.futo.platformplayer.api.media.models.PlatformAuthorLink
import com.futo.platformplayer.api.media.models.contents.IPlatformContent
import com.futo.platformplayer.api.media.models.video.SerializedPlatformVideo
import com.futo.platformplayer.models.ChannelContentFilters
import com.futo.platformplayer.models.ContentFilter
import com.futo.platformplayer.models.ContentFilterRule
import com.futo.platformplayer.models.ContentFilterRule.Mode
import com.futo.platformplayer.models.ContentVisibility
import com.futo.platformplayer.models.ContentVisibility.HiddenReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentFilterTests {
    @Test
    fun noRulesMeansNoFilter() {
        assertNull(ContentFilter.of(listOf()));
        assertNull(ContentFilter.of(listOf(ContentFilterRule("("), ContentFilterRule(""))));
    }

    @Test
    fun blacklistHidesMatches() {
        val f = ContentFilter.of(listOf(ContentFilterRule("#shorts|live ?stream")))!!;
        assertFalse(f.isAllowed("Funny cat #Shorts"));
        assertFalse(f.isAllowed("Sunday LIVESTREAM"));
        assertTrue(f.isAllowed("A normal video"));
    }

    @Test
    fun caseSensitiveRule() {
        val f = ContentFilter.of(listOf(ContentFilterRule("ASMR", caseSensitive = true)))!!;
        assertFalse(f.isAllowed("ASMR video"));
        assertTrue(f.isAllowed("asmr video"));
    }

    @Test
    fun whitelistRequiresAnyMatch() {
        val f = ContentFilter.of(listOf(
            ContentFilterRule("^Episode \\d+", Mode.WHITELIST),
            ContentFilterRule("tutorial", Mode.WHITELIST)
        ))!!;
        assertTrue(f.isAllowed("Episode 12: the end"));
        assertTrue(f.isAllowed("Rust Tutorial"));
        assertFalse(f.isAllowed("Vlog"));
        assertFalse(f.isAllowed(null));
    }

    @Test
    fun blacklistWinsOverWhitelist() {
        val f = ContentFilter.of(listOf(
            ContentFilterRule("episode", Mode.WHITELIST),
            ContentFilterRule("trailer", Mode.BLACKLIST)
        ))!!;
        assertTrue(f.isAllowed("Episode 1"));
        assertFalse(f.isAllowed("Episode 2 trailer"));
    }

    @Test
    fun invalidRulesAreIgnored() {
        val f = ContentFilter.of(listOf(ContentFilterRule("[unclosed"), ContentFilterRule("ok")))!!;
        assertFalse(f.isAllowed("this is ok"));
        assertTrue(f.isAllowed("[unclosed"));
        assertTrue(ContentFilterRule.compile("[unclosed", false).isFailure);
    }

    @Test
    fun serializationRoundTrip() {
        val rules = listOf(ContentFilterRule("a", Mode.WHITELIST, true), ContentFilterRule("b"));
        val json = kotlinx.serialization.json.Json.encodeToString(rules);
        assertEquals(rules, kotlinx.serialization.json.Json.decodeFromString<List<ContentFilterRule>>(json));
        val old = kotlinx.serialization.json.Json.decodeFromString<ContentFilterRule>("{\"pattern\":\"x\"}");
        assertEquals(Mode.BLACKLIST, old.mode);
    }

    @Test
    fun lengthLimits() {
        assertNull(ContentFilter.of(listOf(), 0, 0));
        val f = ContentFilter.of(listOf(), 60, 600)!!;
        assertFalse(f.isAllowed("short", 59));
        assertTrue(f.isAllowed("ok", 60));
        assertTrue(f.isAllowed("ok", 600));
        assertFalse(f.isAllowed("long", 601));
        //Unknown length is kept.
        assertTrue(f.isAllowed("live", 0));
        assertTrue(f.isAllowed("post", null));
        val minOnly = ContentFilter.of(listOf(), 120, 0)!!;
        assertTrue(minOnly.isAllowed("x", 100000));
        assertFalse(minOnly.isAllowed("x", 119));
    }

    @Test
    fun lengthAndTitleCombine() {
        val f = ContentFilter.of(listOf(ContentFilterRule("trailer")), 0, 3600)!!;
        assertFalse(f.isAllowed("Trailer", 100));
        assertFalse(f.isAllowed("Stream", 7200));
        assertTrue(f.isAllowed("Video", 1000));
    }

    @Test
    fun parseAndFormatDuration() {
        assertEquals(0L, ContentFilter.parseDuration(" ").getOrThrow());
        assertEquals(300L, ContentFilter.parseDuration("5").getOrThrow());
        assertEquals(270L, ContentFilter.parseDuration("4:30").getOrThrow());
        assertEquals(3723L, ContentFilter.parseDuration("1:02:03").getOrThrow());
        assertTrue(ContentFilter.parseDuration("1:60").isFailure);
        assertTrue(ContentFilter.parseDuration("abc").isFailure);
        assertTrue(ContentFilter.parseDuration("1::2").isFailure);
        assertEquals("4:30", ContentFilter.formatDuration(270));
        assertEquals("1:02:03", ContentFilter.formatDuration(3723));
        assertEquals("", ContentFilter.formatDuration(0));
    }

    @Test
    fun globalAndChannelFiltersCombine() {
        val global = ContentFilter.of(listOf(
            ContentFilterRule("#shorts"),
            ContentFilterRule("review|guide", Mode.WHITELIST)
        ));
        val channel = ContentFilter.of(listOf(ContentFilterRule("sponsor")))!!;
        val f = ChannelContentFilters(mapOf("https://a" to channel), global);
        //Global rules apply to every channel, filtered or not.
        assertTrue(f.isAllowed("https://b", "Camera review", null));
        assertFalse(f.isAllowed("https://b", "Camera review #shorts", null));
        assertFalse(f.isAllowed("https://b", "Vlog", null));
        //Channel rules apply on top of the global ones.
        assertTrue(f.isAllowed("https://a", "Beginner guide", null));
        assertFalse(f.isAllowed("https://a", "Beginner guide, sponsor segment", null));
    }

    @Test
    fun globalLengthLimits() {
        val f = ChannelContentFilters(mapOf(), ContentFilter.of(listOf(), minDurationSec = 60));
        assertFalse(f.isEmpty);
        assertFalse(f.isAllowed("https://b", "Short", 30));
        assertTrue(f.isAllowed("https://b", "Long", 600));
        assertTrue(f.isAllowed("https://b", "Unknown length", null));
        assertTrue(ChannelContentFilters(mapOf()).isEmpty);
    }

    @Test
    fun videosCanBeHiddenWithoutChannelRules() {
        val global = ContentFilter.of(listOf(ContentFilterRule("trailer")), minDurationSec = 60);
        val watched = video("Previous episode");
        val visibility = ContentVisibility(null, global) { it.url == watched.url };

        assertEquals(HiddenReason.GLOBAL_FILTER, visibility.hiddenReason(video("Trailer")));
        assertEquals(HiddenReason.GLOBAL_FILTER, visibility.hiddenReason(video("Short clip", duration = 30)));
        assertEquals(HiddenReason.WATCHED, visibility.hiddenReason(watched));
        assertNull(visibility.hiddenReason(video("New episode")));
    }

    @Test
    fun removingAChannelRuleOnlyRevealsVideosAllowedByOtherFilters() {
        val channel = ContentFilter.of(listOf(ContentFilterRule("episode")));
        val global = ContentFilter.of(listOf(ContentFilterRule("trailer")));
        val watched = video("Previous episode");
        val isHiddenAsWatched = { item: IPlatformContent -> item.url == watched.url };
        val currentVisibility = ContentVisibility(channel, global, isHiddenAsWatched);
        val editedVisibility = ContentVisibility(null, global, isHiddenAsWatched);

        val next = video("New episode");
        val trailer = video("Episode trailer");
        assertEquals(HiddenReason.CHANNEL_FILTER, currentVisibility.hiddenReason(next));
        assertEquals(HiddenReason.CHANNEL_FILTER, currentVisibility.hiddenReason(trailer));
        assertEquals(HiddenReason.CHANNEL_FILTER, currentVisibility.hiddenReason(watched));
        assertNull(editedVisibility.hiddenReason(next));
        assertEquals(HiddenReason.GLOBAL_FILTER, editedVisibility.hiddenReason(trailer));
        assertEquals(HiddenReason.WATCHED, editedVisibility.hiddenReason(watched));
    }

    private fun video(title: String, duration: Long = 120) = SerializedPlatformVideo(
        id = PlatformID("test", title),
        name = title,
        author = PlatformAuthorLink.UNKNOWN,
        url = "https://example.com/${title.replace(' ', '-')}",
        duration = duration,
        viewCount = 0
    );
}
