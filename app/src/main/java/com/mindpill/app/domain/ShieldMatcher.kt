package com.mindpill.app.domain

/**
 * Offline matcher for the 18+ Shield. Checks URL-bar text, page titles and web-view text against
 * blocked domains (with sub-domains), adult TLDs, distinctive substrings, and whole-word keywords
 * or phrases. Word boundaries keep innocent words like "Sussex" or "analysis" from matching.
 */
class ShieldMatcher(
    domains: Collection<String>,
    keywords: Collection<String>,
    substrings: Collection<String> = emptyList(),
    tlds: Collection<String> = emptyList(),
) {
    enum class Kind { DOMAIN, TLD, SUBSTRING, KEYWORD }

    data class Match(val term: String, val kind: Kind)

    private val domainSet: Set<String> = domains.mapNotNull { normalizeDomain(it) }.toSet()
    private val keywordList: List<String> = keywords.map { normalizeKeyword(it) }.filter { it.isNotEmpty() }.distinct()
    private val substringList: List<String> = substrings.map { it.lowercase().trim() }.filter { it.length >= 3 }.distinct()
    private val tldSet: Set<String> = tlds.map { it.lowercase().trim().trimStart('.') }.filter { it.isNotEmpty() }.toSet()

    val size: Int get() = domainSet.size + keywordList.size + substringList.size + tldSet.size

    fun match(text: String?): Match? {
        if (text.isNullOrBlank()) return null
        val lower = text.lowercase()

        for (host in HOST_REGEX.findAll(lower).map { it.value.trim('.', '-') }) {
            matchHost(host)?.let { return it }
        }
        for (s in substringList) {
            if (lower.contains(s)) return Match(s, Kind.SUBSTRING)
        }
        val padded = " " + tokenize(lower) + " "
        for (k in keywordList) {
            if (padded.contains(" $k ")) return Match(k, Kind.KEYWORD)
        }
        return null
    }

    fun matchHost(host: String): Match? {
        val h = host.removePrefix("www.")
        var candidate = h
        while (true) {
            if (candidate in domainSet) return Match(candidate, Kind.DOMAIN)
            val dot = candidate.indexOf('.')
            if (dot < 0) break
            candidate = candidate.substring(dot + 1)
        }
        val tld = h.substringAfterLast('.', "")
        if (tld in tldSet) return Match(".$tld", Kind.TLD)
        return null
    }

    companion object {
        private val HOST_REGEX = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,24}""")
        private val NON_WORD = Regex("[^a-z0-9]+")

        fun tokenize(text: String): String = text.lowercase().split(NON_WORD).filter { it.isNotEmpty() }.joinToString(" ")

        fun normalizeKeyword(raw: String): String = tokenize(raw)

        /** Accepts "https://www.Example.com/path" and returns "example.com"; null if not a domain. */
        fun normalizeDomain(raw: String): String? {
            var d = raw.trim().lowercase()
            d = d.substringAfter("://")
            d = d.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
            d = d.removePrefix("www.").trim('.')
            return if (d.contains('.') && HOST_REGEX.matches(d)) d else null
        }

        fun withBuiltIns(customKeywords: Collection<String> = emptyList(), customDomains: Collection<String> = emptyList()) =
            ShieldMatcher(
                domains = BuiltInBlocklist.domains + customDomains,
                keywords = BuiltInBlocklist.keywords + customKeywords,
                substrings = BuiltInBlocklist.substrings,
                tlds = BuiltInBlocklist.tlds,
            )
    }
}
