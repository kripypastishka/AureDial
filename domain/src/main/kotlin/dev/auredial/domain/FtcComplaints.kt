package dev.auredial.domain

import java.io.BufferedReader
import java.io.IOException
import java.io.Reader
import java.time.LocalDate
import java.time.format.DateTimeParseException

private const val MAX_REPORT_AGE_DAYS = 14L
private const val REPORT_FILES = 3
private const val REPORT_COLUMNS = 8
private const val MAX_DISTINCT_NUMBERS = 100_000
private val listing = Regex(
    """href\s*=\s*["'](?:https://www\.ftc\.gov)?/sites/default/files/DNC_Complaint_Numbers_(\d{4}-\d{2}-\d{2})\.csv["']""",
    RegexOption.IGNORE_CASE,
)
private val nanpNumber = Regex("[2-9][0-9]{2}[2-9][0-9]{6}")

data class FtcSnapshot(val published: LocalDate, val numbers: Set<String>) {
    fun isFresh(today: LocalDate): Boolean = isFtcPublicationFresh(published, today)

    fun warns(number: String?, rules: Rules, today: LocalDate): Boolean =
        isFresh(today) && number != null && number !in rules.allowed && number in numbers
}

fun isFtcPublicationFresh(published: LocalDate, today: LocalDate): Boolean =
    published in today.minusDays(MAX_REPORT_AGE_DAYS)..today

/** Exact North American Numbering Plan numbers. Never match a prefix or a shortened number. */
fun isFtcNumber(number: String): Boolean =
    number.length == 12 && number.startsWith("+1") && nanpNumber.matches(number.substring(2))

/** FTC data is unverified. Require three distinct reports with recent calls on at least two days. */
fun readFtcSnapshot(index: String, today: LocalDate, load: (LocalDate) -> Reader): FtcSnapshot {
    val recent = today.minusDays(MAX_REPORT_AGE_DAYS)..today
    val days = listing.findAll(index)
        .mapNotNull { parseDate(it.groupValues[1]) }
        .filter { it in recent }
        .distinct().sortedDescending().take(REPORT_FILES).toList()
    if (days.size < 2) throw IOException("FTC listing has fewer than two recent files")

    val reports = mutableMapOf<String, Reports>()
    for (day in days) {
        load(day).buffered().use { reader ->
            val header = reader.readFtcRow(first = true)
            if (header == null || header.size != REPORT_COLUMNS || header.take(3) !=
                listOf("Company_Phone_Number", "Created_Date", "Violation_Date")
            ) throw IOException("Unrecognized FTC CSV header")

            var valid = 0
            while (true) {
                val row = reader.readFtcRow() ?: break
                if (row.size == 1 && row[0].isEmpty()) continue
                if (row.size != REPORT_COLUMNS) throw IOException("Unexpected FTC CSV record")
                val number = row[0]
                if (!nanpNumber.matches(number)) continue
                val filed = parseDate(row[1].take(10)) ?: continue
                val occurred = parseDate(row[2].take(10)) ?: continue
                if (filed !in recent || occurred !in recent || occurred > filed) continue
                valid++
                reports.getOrPut(number) {
                    if (reports.size == MAX_DISTINCT_NUMBERS) throw IOException("FTC has too many distinct numbers")
                    Reports(occurred)
                }.add(row[1], row[2], occurred)
            }
            if (valid == 0) throw IOException("FTC CSV contains no recent complete reports")
        }
    }
    return FtcSnapshot(days.first(), reports.asSequence().filter { it.value.repeated }.map { "+1${it.key}" }.toSet())
}

private class Reports(private val firstDay: LocalDate) {
    private val reports = mutableSetOf<Pair<String, String>>()
    private var multipleDays = false
    val repeated: Boolean get() = multipleDays && reports.size >= 3

    fun add(filed: String, occurred: String, day: LocalDate) {
        if (repeated) return
        multipleDays = multipleDays || day != firstDay
        if (reports.size < 3) reports.add(filed to occurred)
    }
}

private fun parseDate(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

/** Read one CSV record, including doubled quotes and newlines in quoted fields. */
private fun BufferedReader.readFtcRow(first: Boolean = false): List<String>? {
    var next = read()
    if (first && next == 0xfeff) next = read()
    if (next == -1) return null
    val fields = ArrayList<String>(REPORT_COLUMNS)
    while (true) {
        val field = StringBuilder()
        fun append(value: Int) {
            if (field.length == 4096) throw IOException("FTC field too long")
            field.append(value.toChar())
        }
        if (next == '"'.code) {
            while (true) {
                next = read()
                if (next == -1) throw IOException("Unterminated FTC field")
                if (next == '"'.code) {
                    next = read()
                    if (next != '"'.code) break
                }
                append(next)
            }
        } else {
            while (next != ','.code && next != '\r'.code && next != '\n'.code && next != -1) {
                if (next == '"'.code) throw IOException("Unexpected FTC quote")
                append(next)
                next = read()
            }
        }
        fields.add(field.toString())
        when (next) {
            ','.code -> {
                if (fields.size == REPORT_COLUMNS) throw IOException("Too many FTC columns")
                next = read()
            }
            '\r'.code -> {
                mark(1)
                if (read() != '\n'.code) reset()
                return fields
            }
            '\n'.code, -1 -> return fields
            else -> throw IOException("Invalid FTC CSV delimiter")
        }
    }
}
