package com.nurseflow.app.feature.roster

import com.nurseflow.app.core.network.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

class PublishedRosterSummaryTest {
    private fun day(date: String, code: String) = MineDay(LocalDate.parse(date), code, "07:00–15:00")

    private fun timed(date: String, code: String, start: String, end: String) =
        MineDay(LocalDate.parse(date), code, "", Instant.parse(start), Instant.parse(end))

    @Test fun nextShiftUsesTheShiftsRealStartAndEnd() {
        val day = timed("2026-12-03", "D", "2026-12-02T22:00:00Z", "2026-12-03T06:00:00Z")
        val night = timed("2026-12-03", "N", "2026-12-03T13:00:00Z", "2026-12-03T22:00:00Z")
        val later = timed("2026-12-05", "E", "2026-12-05T06:00:00Z", "2026-12-05T14:00:00Z")
        val days = listOf(day, night, later)
        // Running now stays on top.
        assertEquals(NextShift(day, true), nextShift(days, Instant.parse("2026-12-03T01:00:00Z")))
        // A day shift that already ended today is not "next"; the night shift is.
        assertEquals(NextShift(night, false), nextShift(days, Instant.parse("2026-12-03T07:00:00Z")))
        // A night shift past midnight is still in progress until it ends.
        assertEquals(NextShift(night, true), nextShift(days, Instant.parse("2026-12-03T21:00:00Z")))
        assertEquals(NextShift(later, false), nextShift(days, Instant.parse("2026-12-03T22:00:00Z")))
        assertNull(nextShift(days, Instant.parse("2026-12-06T00:00:00Z")))
        assertNull(nextShift(emptyList(), Instant.parse("2026-12-01T00:00:00Z")))
    }

    @Test fun theScreenWakesAtTheNextShiftStartOrEndSoAFinishedShiftDropsOff() {
        val night = timed("2026-12-03", "N", "2026-12-03T13:00:00Z", "2026-12-03T22:00:00Z")
        // 30 seconds before the night shift ends: wake just after it ends, then the card moves on.
        val before = Instant.parse("2026-12-03T21:59:30Z")
        val wait = nextRefreshDelay(listOf(night), before)
        assertTrue(wait.toMillis() in 30_000..30_010)
        val after = before.plus(wait)
        assertNull(nextShift(listOf(night), after))
        assertEquals(NextShift(night, true), nextShift(listOf(night), before))
        // Far from any boundary (or with none left) it still re-reads the clock every minute.
        assertEquals(java.time.Duration.ofMinutes(1), nextRefreshDelay(listOf(night), Instant.parse("2026-12-01T00:00:00Z")))
        assertEquals(java.time.Duration.ofMinutes(1), nextRefreshDelay(emptyList(), Instant.parse("2026-12-01T00:00:00Z")))
    }

    @Test fun personalCalendarKeepsTheInstantsForNextShift() {
        val calendar = PublishedPersonalCalendarDto("2026-12", "Asia/Seoul", listOf(
            PersonalAssignmentDto("2026-12-03", "N", "2026-12-03T13:00:00Z", "2026-12-03T22:00:00Z"),
        ))
        val day = (calendar.toContent() as RosterContent.Mine).days.single()
        assertEquals(Instant.parse("2026-12-03T13:00:00Z"), day.start)
        assertEquals("22:00–07:00", day.timeLabel)
    }

    @Test fun countsKeepTheOrderCodesFirstAppearAndShowNoHours() {
        val days = listOf(day("2026-12-01", "N"), day("2026-12-02", "D"), day("2026-12-03", "N"))
        assertEquals(listOf("N" to 2, "D" to 1), shiftCounts(days))
    }

    @Test fun shortDaysListEachShiftWithEmptySlotsAndSeniorGaps() {
        val calendar = PublishedWardCalendarDto("2026-12", "Asia/Seoul", listOf(
            StaffingSlotDto("2026-12-01", "t-d", "2026-11-30T22:00:00Z", "2026-12-01T06:00:00Z", "UNFILLED", null, "D", seniorRequired = true),
            StaffingSlotDto("2026-12-01", "t-d", "2026-11-30T22:00:00Z", "2026-12-01T06:00:00Z", "UNFILLED", null, "D"),
            StaffingSlotDto("2026-12-01", "t-n", "2026-12-01T14:00:00Z", "2026-12-01T22:00:00Z", "FILLED", AssignmentDto("가상 간호사 둘"), "N"),
            StaffingSlotDto("2026-12-02", "t-n", "2026-12-02T14:00:00Z", "2026-12-02T22:00:00Z", "FILLED", AssignmentDto("가상 간호사 둘"), "N"),
        ))
        val days = (calendar.toContent() as RosterContent.Ward).days
        assertEquals(listOf(true, false), days.map { it.short })
        assertEquals(listOf("D 2명 부족 · 선임 1명 필요"), shortageLines(days[0]))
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

    @Test fun offShowsOnlyWhereStatedAndOtherDaysStayUnassigned() {
        val days = listOf(day("2026-12-01", "D"))
        val rests = mapOf(LocalDate.parse("2026-12-03") to "OF", LocalDate.parse("2026-12-04") to "SOF")
        assertEquals(listOf("D"), mineDayCodes(days, rests, LocalDate.parse("2026-12-01")))
        assertEquals(listOf("OF"), mineDayCodes(days, rests, LocalDate.parse("2026-12-03")))
        assertEquals(listOf("SOF"), mineDayCodes(days, rests, LocalDate.parse("2026-12-04")))
        assertEquals(listOf(UNASSIGNED_MARK), mineDayCodes(days, rests, LocalDate.parse("2026-12-02")))
        assertEquals(emptyList<String>(), mineDayCodes(emptyList(), emptyMap(), LocalDate.parse("2026-12-02")))
    }

    @Test fun wardDayListsPeopleByTeamInTheServersOrder() {
        val slot = { id: String, name: String -> StaffingSlotDto("2026-12-01", "t-d", "2026-12-01T00:00:00Z", "2026-12-01T08:00:00Z", "FILLED", AssignmentDto(name, id), "D") }
        val members = listOf(PublishedMemberDto("n3", "가상 하", "t-b", "가상 B팀"), PublishedMemberDto("n1", "가상 다", "t-a", "가상 A팀"),
            PublishedMemberDto("n2", "가상 가", "t-a", "가상 A팀"), PublishedMemberDto("n4", "가상 나"))
        val ward = PublishedWardCalendarDto("2026-12", "Asia/Seoul", listOf(slot("n2", "가상 가"), slot("n4", "가상 나"), slot("n1", "가상 다"), slot("n3", "가상 하")),
            members = members).toContent() as RosterContent.Ward
        val group = ward.days.single().groups.single()
        assertEquals(listOf("가상 하", "가상 다", "가상 가", "가상 나"), group.names)
        assertEquals(listOf("가상 B팀" to listOf("가상 하"), "가상 A팀" to listOf("가상 다", "가상 가"), "팀 없음" to listOf("가상 나")), group.byTeam)
        // An older server sends no members: names stay in name order, without team lines.
        val old = PublishedWardCalendarDto("2026-12", "Asia/Seoul", listOf(slot("n1", "가상 다"), slot("n2", "가상 가"))).toContent() as RosterContent.Ward
        assertEquals(listOf("가상 가", "가상 다"), old.days.single().groups.single().names)
        assertTrue(old.days.single().groups.single().byTeam.isEmpty())
    }

    @Test fun aTeamNamedUnassignedStaysSeparateFromNursesWithoutATeam() {
        val slot = { id: String -> StaffingSlotDto("2026-12-01", "s", "2026-12-01T00:00:00Z", "2026-12-01T08:00:00Z", "FILLED", AssignmentDto(id, id), "D") }
        val members = listOf(PublishedMemberDto("a", "a", "actual-team", "팀 없음"), PublishedMemberDto("b", "b"))
        val ward = PublishedWardCalendarDto("2026-12", "Asia/Seoul", listOf(slot("b"), slot("a")), members = members).toContent() as RosterContent.Ward
        assertEquals(listOf("팀 없음" to listOf("a"), "팀 없음" to listOf("b")), ward.days.single().groups.single().byTeam)
    }

    @Test fun approvedLeaveShowsAsVyOrHalfDayNotUnassigned() {
        val mine = PublishedPersonalCalendarDto("2026-12", "Asia/Seoul", listOf(PersonalAssignmentDto("2026-12-05", "D", "2026-12-04T22:00:00Z", "2026-12-05T06:00:00Z")),
            leaveDays = listOf(PersonalRestDayDto("2026-12-02", "APPROVED_LEAVE"), PersonalRestDayDto("2026-12-05", "APPROVED_HALF_DAY"))).toContent() as RosterContent.Mine
        assertEquals(listOf("VY"), mineDayCodes(mine.days, mine.rests, LocalDate.parse("2026-12-02"), mine.leaves))
        assertEquals(listOf("D", "반차"), mineDayCodes(mine.days, mine.rests, LocalDate.parse("2026-12-05"), mine.leaves))
        assertEquals(listOf(UNASSIGNED_MARK), mineDayCodes(mine.days, mine.rests, LocalDate.parse("2026-12-03"), mine.leaves))
        val ward = PublishedWardCalendarDto("2026-12", "Asia/Seoul", emptyList(),
            leaveDays = listOf(PublishedRestDayDto("n2", "가상 나", "2026-12-02", "APPROVED_LEAVE"), PublishedRestDayDto("n1", "가상 가", "2026-12-02", "APPROVED_HALF_DAY"))).toContent() as RosterContent.Ward
        assertEquals(listOf(WardRest("가상 가", "반차"), WardRest("가상 나", "VY")), ward.leaves[LocalDate.parse("2026-12-02")])
    }

    @Test fun publishedRestDaysMapApartFromUnfilledSlots() {
        val mine = PublishedPersonalCalendarDto("2026-12", "Asia/Seoul", emptyList(), restDays = listOf(PersonalRestDayDto("2026-12-03", "OF"))).toContent() as RosterContent.Mine
        assertEquals(mapOf(LocalDate.parse("2026-12-03") to "OF"), mine.rests)
        val ward = PublishedWardCalendarDto("2026-12", "Asia/Seoul", listOf(
            StaffingSlotDto("2026-12-01", "t-n", "2026-12-01T14:00:00Z", "2026-12-01T22:00:00Z", "UNFILLED", null, "N"),
        ), restDays = listOf(PublishedRestDayDto("n-1", "가상 둘", "2026-12-01", "OF"), PublishedRestDayDto("n-2", "가상 하나", "2026-12-01", "SOF"))).toContent() as RosterContent.Ward
        assertEquals(1, ward.days.single().groups.single().unfilled)
        assertEquals(listOf(WardRest("가상 둘", "OF"), WardRest("가상 하나", "SOF")), ward.rests[LocalDate.parse("2026-12-01")])
    }
}
