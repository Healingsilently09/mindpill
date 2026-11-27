package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ShieldMatcherTest {
    private val shield = ShieldMatcher.withBuiltIns()

    @Test fun `blocks listed domains and their sub-domains`() {
        assertEquals(ShieldMatcher.Match("pornhub.com", ShieldMatcher.Kind.DOMAIN), shield.match("https://www.pornhub.com/view_video.php"))
        assertEquals("xhamster.com", shield.match("m.xhamster.com")?.term)
        assertEquals(ShieldMatcher.Kind.DOMAIN, shield.match("onlyfans.com/someone")?.kind)
    }

    @Test fun `blocks adult top level domains`() {
        assertEquals(ShieldMatcher.Match(".xxx", ShieldMatcher.Kind.TLD), shield.match("example.xxx"))
        assertEquals(ShieldMatcher.Kind.TLD, shield.match("https://something.porn/page")?.kind)
    }

    @Test fun `catches searches and titles by keyword`() {
        assertEquals(ShieldMatcher.Kind.KEYWORD, shield.match("free sex videos online")?.kind)
        assertEquals("milf", shield.match("Hot MILF pics")?.term)
        assertEquals(ShieldMatcher.Kind.SUBSTRING, shield.match("google.com/search?q=xnxx")?.kind)
        assertEquals("hentai", shield.match("watch hentaiworld stuff")?.term)
    }

    @Test fun `does not flag innocent text`() {
        listOf(
            "https://www.bbc.co.uk/news/uk-england-sussex",
            "Data analysis tutorial",
            "Essex county council",
            "Middlesex University",
            "Sex education curriculum review",
            "Adult education classes near me",
            "Therapist explains anxiety",
            "Sextant navigation basics",
            "github.com/Kotlin/kotlinx.coroutines",
            "google.com/search?q=kotlin+coroutines",
        ).forEach { assertNull("Flagged: $it", shield.match(it)) }
        assertNull(shield.match(null))
        assertNull(shield.match("   "))
    }

    @Test fun `custom keywords use word boundaries`() {
        val custom = ShieldMatcher.withBuiltIns(customKeywords = listOf("Cheat Codes"))
        assertEquals(ShieldMatcher.Match("cheat codes", ShieldMatcher.Kind.KEYWORD), custom.match("Best CHEAT-codes 2026"))
        assertNull(custom.match("cheating on a diet"))
    }

    @Test fun `custom domains match sub-domains only on a dot boundary`() {
        val custom = ShieldMatcher.withBuiltIns(customDomains = listOf("https://www.Distracting.io/path"))
        assertEquals("distracting.io", custom.match("news.distracting.io/today")?.term)
        assertNull(custom.match("notdistracting.io"))
    }

    @Test fun `normalises user supplied domains`() {
        assertEquals("example.com", ShieldMatcher.normalizeDomain("HTTPS://Www.Example.COM:8080/x?y=1"))
        assertEquals("sub.example.org", ShieldMatcher.normalizeDomain("sub.example.org"))
        assertNull(ShieldMatcher.normalizeDomain("not a domain"))
        assertNull(ShieldMatcher.normalizeDomain("localhost"))
    }

    @Test fun `built in list is sizeable and every domain parses`() {
        assertNotNull(shield)
        BuiltInBlocklist.domains.forEach { assertNotNull("Bad domain $it", ShieldMatcher.normalizeDomain(it)) }
        assert(BuiltInBlocklist.domains.size >= 150) { "only ${BuiltInBlocklist.domains.size} domains" }
    }
}
