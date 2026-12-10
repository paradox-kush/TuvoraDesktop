package com.nuvio.app.core.format

import java.time.LocalDate
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.WeekFields
import java.util.Locale

private const val TemplateOrder = "yMEd"
private val MonthName = Regex("M{3,}|L{3,}")
private val Weekday = Regex("E+|c{3,}")

internal actual fun formatDateSkeleton(isoDate: String, localeTag: String, skeleton: String): String {
    val locale = Locale.forLanguageTag(localeTag)
    val template = skeleton.toList().sortedBy(TemplateOrder::indexOf).joinToString("")
    val months = skeleton.count { it == 'M' }
    val weekdays = skeleton.count { it == 'E' }
    val pattern = localizedSkeletonPattern(template, locale)
        .replace(MonthName) { it.value.take(1).repeat(months) }
        .replace(Weekday) { it.value.take(1).repeat(weekdays) }
    return DateTimeFormatter.ofPattern(pattern, locale).format(LocalDate.parse(isoDate))
}

/**
 * Fork: the skeleton overload of getLocalizedDateTimePattern exists from JDK 19; Tuvora's desktop builds and
 * bundled runtime are JDK 17 (upstream builds on 25). Call it when present, else a plain y-M-E-d pattern in the
 * skeleton's order, so a date always renders.
 */
private val skeletonPatternMethod = runCatching {
    DateTimeFormatterBuilder::class.java.getMethod(
        "getLocalizedDateTimePattern",
        String::class.java,
        java.time.chrono.Chronology::class.java,
        Locale::class.java,
    )
}.getOrNull()

internal fun localizedSkeletonPattern(template: String, locale: Locale): String =
    skeletonPatternMethod
        ?.let { method -> runCatching { method.invoke(null, template, IsoChronology.INSTANCE, locale) as String }.getOrNull() }
        ?: fallbackSkeletonPattern(template)

internal fun fallbackSkeletonPattern(template: String): String {
    val weekday = template.filter { it == 'E' }
    val month = template.filter { it == 'M' }
    val day = template.filter { it == 'd' }
    val year = template.filter { it == 'y' }
    val date = listOfNotNull(
        month.takeIf { it.isNotEmpty() }?.let { if (it.length >= 3) it else "M" },
        day.takeIf { it.isNotEmpty() }?.let { "d" },
    ).joinToString(" ")
    return listOfNotNull(
        weekday.takeIf { it.isNotEmpty() },
        date.takeIf { it.isNotEmpty() },
        year.takeIf { it.isNotEmpty() }?.let { "y" },
    ).joinToString(", ")
}

internal actual fun firstDayOfWeek(): Int = WeekFields.of(Locale.getDefault()).firstDayOfWeek.value
