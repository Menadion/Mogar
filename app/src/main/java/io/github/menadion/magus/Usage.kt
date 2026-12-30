package io.github.menadion.magus

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// How many location updates this phone sent on one day, and how many of those the open map sent.
data class UsageDay(val day: String, val sent: Int, val fromMap: Int)

// Counts this phone's location updates per day (M's call, 2026-12-31): real numbers first, so a free
// allowance per family can be chosen from them later. It only counts. Nothing slows, nothing shows.
//
// The count rides on the location write itself (Family.sendLocation), so it costs no extra Firestore
// reads or writes. tools/read-usage.mjs adds the phones up per family, and reads the same format.
object Usage {
    const val KEEP_DAYS = 14
    private const val PREFIX = "v1:"

    // Firestore's free limit starts over at midnight Pacific, so a day here is the same day.
    private val RESET_ZONE = ZoneId.of("America/Los_Angeles")

    fun dayOf(nowMillis: Long): String =
        Instant.ofEpochMilli(nowMillis).atZone(RESET_ZONE).toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)

    fun add(days: List<UsageDay>, nowMillis: Long, fromMap: Boolean): List<UsageDay> {
        val today = dayOf(nowMillis)
        val soFar = days.firstOrNull { it.day == today } ?: UsageDay(today, 0, 0)
        val counted = soFar.copy(sent = soFar.sent + 1, fromMap = soFar.fromMap + if (fromMap) 1 else 0)
        return (days.filter { it.day != today } + counted).sortedBy { it.day }.takeLast(KEEP_DAYS)
    }

    // "v1:20261230,288,0;20261231,640,410". One string, because the write merges: in a map field, days
    // dropped here would stay on the server for good.
    fun encode(days: List<UsageDay>): String =
        days.joinToString(";", prefix = PREFIX) { "${it.day},${it.sent},${it.fromMap}" }

    // Anything unreadable starts the count over; it is never worth a crash.
    fun decode(raw: String?): List<UsageDay> {
        if (raw == null || !raw.startsWith(PREFIX)) return emptyList()
        return raw.substring(PREFIX.length).split(';').map { part ->
            val fields = part.split(',')
            if (fields.size != 3) return emptyList()
            UsageDay(
                day = fields[0],
                sent = fields[1].toIntOrNull() ?: return emptyList(),
                fromMap = fields[2].toIntOrNull() ?: return emptyList(),
            )
        }
    }
}

// The count kept on this phone. Cleared on leaving, so one family's numbers never reach another.
object UsageStore {
    private const val KEY = "usage_v1"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    // Counts one update and returns what goes out with it, that update included.
    @Synchronized
    fun count(context: Context, fromMap: Boolean, nowMillis: Long = System.currentTimeMillis()): String {
        val days = Usage.add(Usage.decode(prefs(context).getString(KEY, null)), nowMillis, fromMap)
        return Usage.encode(days).also { prefs(context).edit().putString(KEY, it).apply() }
    }

    @Synchronized
    fun clear(context: Context) = prefs(context).edit().remove(KEY).apply()
}
