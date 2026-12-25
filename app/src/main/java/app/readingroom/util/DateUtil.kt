package app.readingroom.util

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone

/**
 * Feed timestamps come as RFC-822 ("Wed, 06 Aug 2025 12:00:00 GMT"), ISO-8601, or a few
 * sloppy variants. Everything is converted to epoch milliseconds at ingestion so that
 * ordering and retention are plain number comparisons (the web app's normalize_date()).
 */
object DateUtil {
    /** "yy" reads both "2026" and "26" as 2026; "yyyy" would take "26" for the year 26. */
    private val FALLBACK_PATTERNS = listOf(
        "EEE, dd MMM yy HH:mm:ss zzz",
        "EEE, d MMM yy HH:mm:ss Z",
        "dd MMM yy HH:mm:ss zzz",
        "EEE, dd MMM yy HH:mm zzz",
        "yyyy-MM-dd HH:mm:ss",
    )

    /** Epoch millis, or null when the text is not a recognisable date. */
    fun parse(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        runCatching { return OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(s).toEpochMilli() }
        runCatching {
            val z = ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME)
            // The Daily Star writes "26 Dec 26", which this parser takes for the year 26.
            return (if (z.year < 100) z.plusYears(2000) else z).toInstant().toEpochMilli()
        }
        for (pattern in FALLBACK_PATTERNS) {
            runCatching {
                val f = SimpleDateFormat(pattern, Locale.US)
                f.timeZone = TimeZone.getTimeZone("UTC")
                val d = f.parse(s)
                if (d != null) return d.time
            }
        }
        runCatching { return LocalDate.parse(s.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
        return null
    }

    /** Missing/garbled dates fall back to "now": better than an unsortable value or a dropped entry. */
    fun parseOrNow(raw: String?, now: Long = System.currentTimeMillis()): Long = parse(raw) ?: now

    /** '5m ago', '3h ago', '2d ago', then '9 Oct' (year only when it is not this year). */
    fun ago(epochMs: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        val secs = ((now - epochMs) / 1000).coerceAtLeast(0)
        return when {
            secs < 60 -> "just now"
            secs < 3600 -> "${secs / 60}m ago"
            secs < 86_400 -> "${secs / 3600}h ago"
            secs < 7 * 86_400 -> "${secs / 86_400}d ago"
            else -> {
                val d = Instant.ofEpochMilli(epochMs).atZone(zone)
                val nowYear = Instant.ofEpochMilli(now).atZone(zone).year
                val month = d.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH)
                "${d.dayOfMonth} $month" + if (d.year == nowYear) "" else " ${d.year}"
            }
        }
    }
}
