package dev.auredial.domain

import java.io.IOException
import java.io.StringReader
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FtcComplaintsTest {
    private val today = LocalDate.parse("2026-11-28")
    private val first = LocalDate.parse("2026-11-24")
    private val second = LocalDate.parse("2026-11-23")
    private val reported = "2025550123"
    private val sameDay = "2025550124"
    private val duplicate = "2025550125"
    private val previous = "2025550126"
    private val header = "\uFEFFCompany_Phone_Number,Created_Date,Violation_Date,Consumer_City,Consumer_State,Consumer_Area_Code,Subject,Recorded_Message_Or_Robocall\r\n"

    private fun link(date: LocalDate, root: String = ""): String =
        """<a href="$root/sites/default/files/DNC_Complaint_Numbers_$date.csv">file</a>"""

    private fun row(number: String, filed: String, called: String, city: String = "City"): String =
        "$number,$filed,$called,$city,DC,202,Other,Y\r\n"

    @Test
    fun recentRepeatedComplaintsOnDifferentDaysProduceExactWarnings() {
        val index = link(second) + link(first, "https://www.ftc.gov") + link(first) +
            link(first.plusDays(2), "https://untrusted.example") + link(first.minusDays(40)) + link(today.plusDays(1))
        val requests = mutableListOf<LocalDate>()
        val dates = listOf(first, second)
        val snapshot = readFtcSnapshot(index, today) { date ->
            requests.add(date)
            val text = buildString {
                append(header)
                append(row(reported, "$date 13:00:00", "$date 12:00:00", "\"One, \"\"two\"\"\nthree\""))
                append(row(sameDay, "$date 13:00:00", "$second 12:00:00"))
                append(row(sameDay, "$date 14:00:00", "$second 13:00:00"))
                val matching = row(duplicate, "$date 13:00:00", "$date 12:00:00")
                append(matching)
                append(matching)
                append(row(previous, "$date 15:00:00", "2026-10-23 14:00:00"))
                if (date == first) {
                    append(row(reported, "$date 14:00:00", "$date 12:30:00"))
                    append(row(previous, "$date 16:00:00", "$date 14:00:00"))
                    append(row("79991234567", "$date 14:00:00", "$date 12:30:00"))
                    append(row("0205550123", "$date 14:00:00", "$date 12:30:00"))
                }
            }
            StringReader(text)
        }
        assertEquals(dates, requests)
        assertEquals(FtcSnapshot(first, setOf("+1$reported")), snapshot)
        assertTrue(snapshot.warns("+1$reported", Rules(), today))
        assertFalse(snapshot.warns("+1$reported", Rules(allowed = setOf("+1$reported")), today))
        assertFalse(snapshot.warns(reported, Rules(), today))
        assertFalse(snapshot.warns("+7$reported", Rules(), today))
        assertFalse(snapshot.warns("+1$reported", Rules(), first.plusDays(15)))
        assertFalse(snapshot.warns("+1$reported", Rules(), first.minusDays(1)))
    }

    @Test
    fun unavailableOrMalformedFilesCannotProduceAReplacementSnapshot() {
        assertFailsWith<IOException> { readFtcSnapshot(link(first), today) { error("Insufficient files") } }
        val index = link(first) + link(second)
        for (csv in listOf("<html>error</html>", header, header + "\"unterminated")) {
            assertFailsWith<IOException> { readFtcSnapshot(index, today) { StringReader(csv) } }
        }
    }
}
