package com.mindpill.app.domain.clock

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

data class City(val name: String, val country: String, val zoneId: String)

/** Offline world clock: every zone comes from the device's built-in tz database (java.time). */
object WorldClock {

    /** Curated, searchable cities (any other zone id can still be added by name). */
    val CITIES: List<City> = listOf(
        City("London", "United Kingdom", "Europe/London"),
        City("Paris", "France", "Europe/Paris"),
        City("Berlin", "Germany", "Europe/Berlin"),
        City("Madrid", "Spain", "Europe/Madrid"),
        City("Rome", "Italy", "Europe/Rome"),
        City("Amsterdam", "Netherlands", "Europe/Amsterdam"),
        City("Stockholm", "Sweden", "Europe/Stockholm"),
        City("Athens", "Greece", "Europe/Athens"),
        City("Istanbul", "Türkiye", "Europe/Istanbul"),
        City("Moscow", "Russia", "Europe/Moscow"),
        City("Lisbon", "Portugal", "Europe/Lisbon"),
        City("Dublin", "Ireland", "Europe/Dublin"),
        City("Zurich", "Switzerland", "Europe/Zurich"),
        City("Warsaw", "Poland", "Europe/Warsaw"),
        City("Kyiv", "Ukraine", "Europe/Kyiv"),
        City("Cairo", "Egypt", "Africa/Cairo"),
        City("Lagos", "Nigeria", "Africa/Lagos"),
        City("Nairobi", "Kenya", "Africa/Nairobi"),
        City("Johannesburg", "South Africa", "Africa/Johannesburg"),
        City("Casablanca", "Morocco", "Africa/Casablanca"),
        City("Dubai", "United Arab Emirates", "Asia/Dubai"),
        City("Riyadh", "Saudi Arabia", "Asia/Riyadh"),
        City("Tehran", "Iran", "Asia/Tehran"),
        City("Karachi", "Pakistan", "Asia/Karachi"),
        City("Mumbai", "India", "Asia/Kolkata"),
        City("New Delhi", "India", "Asia/Kolkata"),
        City("Kolkata", "India", "Asia/Kolkata"),
        City("Kathmandu", "Nepal", "Asia/Kathmandu"),
        City("Dhaka", "Bangladesh", "Asia/Dhaka"),
        City("Bangkok", "Thailand", "Asia/Bangkok"),
        City("Jakarta", "Indonesia", "Asia/Jakarta"),
        City("Singapore", "Singapore", "Asia/Singapore"),
        City("Kuala Lumpur", "Malaysia", "Asia/Kuala_Lumpur"),
        City("Manila", "Philippines", "Asia/Manila"),
        City("Hong Kong", "China", "Asia/Hong_Kong"),
        City("Shanghai", "China", "Asia/Shanghai"),
        City("Beijing", "China", "Asia/Shanghai"),
        City("Taipei", "Taiwan", "Asia/Taipei"),
        City("Seoul", "South Korea", "Asia/Seoul"),
        City("Tokyo", "Japan", "Asia/Tokyo"),
        City("Perth", "Australia", "Australia/Perth"),
        City("Adelaide", "Australia", "Australia/Adelaide"),
        City("Brisbane", "Australia", "Australia/Brisbane"),
        City("Sydney", "Australia", "Australia/Sydney"),
        City("Melbourne", "Australia", "Australia/Melbourne"),
        City("Auckland", "New Zealand", "Pacific/Auckland"),
        City("Honolulu", "United States", "Pacific/Honolulu"),
        City("Anchorage", "United States", "America/Anchorage"),
        City("Los Angeles", "United States", "America/Los_Angeles"),
        City("San Francisco", "United States", "America/Los_Angeles"),
        City("Vancouver", "Canada", "America/Vancouver"),
        City("Denver", "United States", "America/Denver"),
        City("Phoenix", "United States", "America/Phoenix"),
        City("Chicago", "United States", "America/Chicago"),
        City("Mexico City", "Mexico", "America/Mexico_City"),
        City("Toronto", "Canada", "America/Toronto"),
        City("New York", "United States", "America/New_York"),
        City("Bogotá", "Colombia", "America/Bogota"),
        City("Lima", "Peru", "America/Lima"),
        City("Santiago", "Chile", "America/Santiago"),
        City("Buenos Aires", "Argentina", "America/Argentina/Buenos_Aires"),
        City("São Paulo", "Brazil", "America/Sao_Paulo"),
        City("Reykjavík", "Iceland", "Atlantic/Reykjavik"),
    )

    /** "+5h 30m", "-3h", "+45m" or "Same time" relative to [home]. */
    fun offsetLabel(zone: ZoneId, home: ZoneId, instant: Instant): String {
        val diff = zone.rules.getOffset(instant).totalSeconds - home.rules.getOffset(instant).totalSeconds
        if (diff == 0) return "Same time"
        val sign = if (diff > 0) "+" else "-"
        val h = abs(diff) / 3600
        val m = (abs(diff) % 3600) / 60
        return sign + when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }

    /** "Today", "Tomorrow" or "Yesterday" in [zone] compared with [home]. */
    fun dayLabel(zone: ZoneId, home: ZoneId, instant: Instant): String {
        val days = ChronoUnit.DAYS.between(instant.atZone(home).toLocalDate(), instant.atZone(zone).toLocalDate())
        return when {
            days > 0 -> "Tomorrow"
            days < 0 -> "Yesterday"
            else -> "Today"
        }
    }

    /** Human name for any zone id: a curated city if known, else the id's last segment. */
    fun cityForZone(zoneId: String): City =
        CITIES.firstOrNull { it.zoneId == zoneId }
            ?: City(zoneId.substringAfterLast('/').replace('_', ' '), zoneId.substringBefore('/').replace('_', ' '), zoneId)

    /** Searches curated cities first, then every tz database zone, all on-device. */
    fun search(query: String, available: Set<String> = ZoneId.getAvailableZoneIds()): List<City> {
        val q = query.trim()
        // Only offer cities whose zone exists in this device's tz database (e.g. Kyiv vs Kiev).
        val known = CITIES.filter { it.zoneId in available }
        val curated = if (q.isEmpty()) known else known.filter { it.name.contains(q, true) || it.country.contains(q, true) }
        if (q.isEmpty()) return curated
        val seenZones = curated.map { it.zoneId }.toSet()
        val extra = available.asSequence()
            .filter { it.contains('/') && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }
            .filter { it !in seenZones && it.replace('_', ' ').contains(q, true) }
            .sorted()
            .map { cityForZone(it) }
            .take(40)
            .toList()
        return curated + extra
    }

    fun isValidZone(zoneId: String): Boolean = runCatching { ZoneId.of(zoneId) }.isSuccess
}
