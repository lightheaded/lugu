package io.github.lightheaded.lugu.core.model

import kotlin.math.roundToLong

/**
 * The storage cap as a listener reads it and types it: a number of gigabytes.
 *
 * A number has two decimals at most, in both directions. Thus the text of a stored cap, saved
 * again with no change, is the same cap.
 */
object StorageCapText {
    private const val GB = 1024L * 1024 * 1024

    /** The least a cap can be. Below it, hardly one long book fits. */
    const val MIN_BYTES = GB / 2

    /** Far above any phone. It only keeps the arithmetic inside a Long. */
    private const val MAX_GB = 1_000_000.0

    private val NUMBER = Regex("""\d+([.,]\d*)?|[.,]\d+""")

    /** "72" or "1.5", for the field. */
    fun number(bytes: Long): String {
        val hundredths = (bytes * 100.0 / GB).roundToLong()
        val fraction = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
        return if (fraction.isEmpty()) "${hundredths / 100}" else "${hundredths / 100}.$fraction"
    }

    /** "72 GB" or "1.5 GB", for a choice. */
    fun label(bytes: Long): String = "${number(bytes)} GB"

    /** The typed number in bytes, or null for no number and for less than [MIN_BYTES]. Takes "1.5" and "1,5". */
    fun parse(text: String): Long? {
        val typed = text.trim().takeIf { NUMBER.matches(it) }?.replace(',', '.')?.toDoubleOrNull() ?: return null
        val hundredths = (typed.coerceAtMost(MAX_GB) * 100).roundToLong()
        return (hundredths * GB / 100).takeIf { it >= MIN_BYTES }
    }

    /** The ready choices, and among them the listener's own number when it is not one of them. */
    fun choices(ready: List<Long>, current: Long): List<Long> = (ready + current).distinct().sorted()
}
