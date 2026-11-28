package com.futo.platformplayer

import com.futo.platformplayer.models.ContentFilter
import com.futo.platformplayer.models.ContentFilterRule
import com.futo.platformplayer.models.ContentFilterRule.Mode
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
}
