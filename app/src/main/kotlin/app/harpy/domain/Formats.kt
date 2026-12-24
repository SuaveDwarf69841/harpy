package app.harpy.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val AU: Locale = Locale.forLanguageTag("en-AU")
private val SHORT_DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val SHORT_DATE_YEAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
private val LONG_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

/** 123450 becomes "$1,234.50". */
fun Long.asMoney(): String {
    val sign = if (this < 0) "-" else ""
    val cents = kotlin.math.abs(this)
    return "$sign$%,d.%02d".format(AU, cents / 100, cents % 100)
}

/** Reads what a person types, such as "1,234.5" or "$80". Null if it is not an amount. */
fun parseCents(text: String): Long? {
    val value = text.replace("$", "").replace(",", "").trim().toBigDecimalOrNull() ?: return null
    if (value.abs() > BigDecimal(10_000_000)) return null
    return value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
}

/** 1234 becomes "123.4 km". */
fun Long.asKm(): String = "%s km".format(tenthsText(this))

fun tenthsText(tenths: Long): String = if (tenths % 10 == 0L) "%,d".format(AU, tenths / 10) else "%,d.%d".format(AU, tenths / 10, tenths % 10)

fun parseTenths(text: String): Long? {
    val value = text.replace(",", "").trim().toBigDecimalOrNull() ?: return null
    if (value.signum() < 0 || value > BigDecimal(100_000)) return null
    return value.movePointRight(1).setScale(0, RoundingMode.HALF_UP).toLong()
}

/** Minutes after midnight become "3:05 pm". Wraps, so 24:30 reads "12:30 am". */
fun Int.asTime(): String {
    val minute = Math.floorMod(this, 24 * 60)
    val hour = minute / 60
    return "%d:%02d %s".format(Locale.ENGLISH, if (hour % 12 == 0) 12 else hour % 12, minute % 60, if (hour < 12) "am" else "pm")
}

/** "1 hr 30 min". */
fun Int.asDuration(): String = listOfNotNull(
    (this / 60).takeIf { it > 0 }?.let { "$it hr" },
    (this % 60).takeIf { it > 0 || this == 0 }?.let { "$it min" },
).joinToString(" ")

fun Long.toDate(): LocalDate = LocalDate.ofEpochDay(this)

/** "Sat 3 Jan", with the year when it is not the current one. */
fun Long.asShortDate(today: Long): String {
    val date = toDate()
    return date.format(if (date.year == today.toDate().year) SHORT_DATE else SHORT_DATE_YEAR)
}

/** "3 January 2027", for documents. */
fun Long.asLongDate(): String = toDate().format(LONG_DATE)

/** "Today", "Tomorrow", or the short date. */
fun Long.asRelativeDate(today: Long): String = when (this - today) {
    0L -> "Today"
    1L -> "Tomorrow"
    -1L -> "Yesterday"
    else -> asShortDate(today)
}
