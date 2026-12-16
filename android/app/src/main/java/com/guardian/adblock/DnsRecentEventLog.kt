package com.guardian.adblock

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class DnsRecentEvent(
    val timestampMillis: Long?,
    val description: String
)

/**
 * Stores a small, on-device DNS event timeline. Legacy "outcome · domain"
 * rows remain readable and are upgraded naturally as new events arrive.
 */
internal object DnsRecentEventLog {
    const val MAX_ENTRIES = 8
    private const val TIMESTAMP_SEPARATOR = '|'

    fun prepend(
        raw: String?,
        outcome: String,
        domain: String,
        timestampMillis: Long = System.currentTimeMillis()
    ): String {
        val newest = "$timestampMillis$TIMESTAMP_SEPARATOR$outcome · $domain"
        return (listOf(newest) + raw.orEmpty().lineSequence().filter { it.isNotBlank() }.toList())
            .take(MAX_ENTRIES)
            .joinToString("\n")
    }

    fun parseLine(line: String): DnsRecentEvent {
        val separator = line.indexOf(TIMESTAMP_SEPARATOR)
        if (separator > 0) {
            val timestamp = line.substring(0, separator).toLongOrNull()
            if (timestamp != null) {
                return DnsRecentEvent(timestamp, line.substring(separator + 1))
            }
        }
        return DnsRecentEvent(null, line)
    }

    fun display(raw: String?): String = raw.orEmpty()
        .lineSequence()
        .filter { it.isNotBlank() }
        .joinToString("\n") { line ->
            val event = parseLine(line)
            val timestamp = event.timestampMillis?.let {
                SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(it))
            }
            if (timestamp == null) event.description else "$timestamp · ${event.description}"
        }
}
