package com.nurseflow.app.feature.roster

import com.nurseflow.app.core.network.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class PublishedRosterSummaryTest {
    private fun day(date: String, code: String) = MineDay(LocalDate.parse(date), code, "07:00–15:00")

    @Test fun nextShiftIsTodayOrTheFirstOneAhead() {
        val days = listOf(day("2026-12-01", "D"), day("2026-12-03", "E"), day("2026-12-05", "N"))
        assertEquals(LocalDate.parse("2026-12-03"), nextShift(days, LocalDate.parse("2026-12-02"))?.date)
        assertEquals(LocalDate.parse("2026-12-03"), nextShift(days, LocalDate.parse("2026-12-03"))?.date)
        assertNull(nextShift(days, LocalDate.parse("2026-12-06")))
        assertNull(nextShift(emptyList(), LocalDate.parse("2026-12-01")))
    }

    @Test fun countsKeepTheOrderCodesFirstAppearAndShowNoHours() {
        val days = listOf(day("2026-12-01", "N"), day("2026-12-02", "D"), day("2026-12-03", "N"))
        assertEquals(listOf("N" to 2, "D" to 1), shiftCounts(days))
    }

    @Test fun wardGroupsCarryThePublishedShiftCode() {
        val calendar = PublishedWardCalendarDto("2026-12", "Asia/Seoul", listOf(
            StaffingSlotDto("2026-12-01", "t-n", "2026-12-01T14:00:00Z", "2026-12-01T22:00:00Z", "FILLED", AssignmentDto("가상 간호사 둘"), "N"),
            StaffingSlotDto("2026-12-01", "t-d", "2026-12-01T22:00:00Z", "2026-12-02T06:00:00Z", "UNFILLED", null, "D"),
        ))
        val groups = (calendar.toContent() as RosterContent.Ward).days.single().groups
        assertEquals(listOf("N", "D"), groups.map { it.code })
        assertEquals(1, groups[1].unfilled)
    }

    @Test fun labelsAreKorean() {
        assertEquals("2026년 12월", monthLabel(YearMonth.of(2026, 12)))
        assertEquals("12월 1일 (화)", dateLabel(LocalDate.parse("2026-12-01")))
    }
}
