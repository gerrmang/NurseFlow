package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.*
import org.junit.Assert.*
import org.junit.Test

class DraftFlowTest {
    private fun slot(id: String, date: String, start: String = "${date}T00:00:00Z", assigned: Boolean = false) = DraftSlot(id, date, "t-d", "D", "DAY", start, "${date}T08:00:00Z",
        status = if (assigned) "FILLED" else "UNFILLED", assignment = if (assigned) SlotAssignmentDto("n-1", "가상 간호사 하나", false) else null)
    private fun roster(vararg slots: DraftSlot) = DraftRoster("r-1", "w1", "2027-01", "DRAFT", 1, "Asia/Seoul", StaffingDto(slots.size, 0, slots.size), slots.toList())
    private fun item(id: String, date: String, reason: String) = UnfilledItemDto(id, date, "t-d", "D", null, reason, "빈 칸")
    private fun check(blocking: List<RuleDiagnosticDto> = emptyList(), general: List<UnfilledItemDto> = emptyList(), senior: List<UnfilledItemDto> = emptyList()) =
        ConfirmationCheckDto("r-1", "DRAFT", 1, blocking.isEmpty(), blocking, UnfilledGroupDto(general.size, general), UnfilledGroupDto(senior.size, senior), HourShortfallGroupDto(0, 0, emptyList()))

    @Test fun stepFollowsTheLoadedDraft() {
        assertEquals(1, draftStep(null, running = false, confirming = false, published = false))
        assertEquals(1, draftStep(roster(), running = false, confirming = false, published = false))
        assertEquals(2, draftStep(roster(slot("a", "2027-01-01")), running = false, confirming = false, published = false))
        assertEquals(2, draftStep(roster(slot("a", "2027-01-01", assigned = true)), running = true, confirming = false, published = false))
        assertEquals(3, draftStep(roster(slot("a", "2027-01-01", assigned = true)), running = false, confirming = false, published = false))
        assertEquals(4, draftStep(roster(slot("a", "2027-01-01", assigned = true)), running = false, confirming = true, published = false))
        assertEquals(5, draftStep(null, running = false, confirming = false, published = true))
    }

    @Test fun rulesComeFirstThenEachDateWithSeniorGapsFirst() {
        val r = roster(slot("x", "2027-01-03", "2027-01-03T08:00:00Z", assigned = true), slot("y", "2027-01-03", "2027-01-03T00:00:00Z", assigned = true))
        val problems = draftProblems(check(
            blocking = listOf(RuleDiagnosticDto("REST_AFTER_NIGHT", "HARD", "Night 다음 날에는 휴식이 필요합니다.", "2027-01-03")),
            general = listOf(item("g2", "2027-01-02", "UNFILLED_SLOT"), item("g1", "2027-01-01", "UNFILLED_SLOT")),
            senior = listOf(item("s2", "2027-01-02", "SENIOR_UNFILLED")),
        ), r)
        assertEquals(listOf(ProblemKind.RULE, ProblemKind.GENERAL, ProblemKind.SENIOR, ProblemKind.GENERAL), problems.map { it.kind })
        assertEquals("y", problems.first().slotId) // the earliest slot on the violation's date
        assertEquals(listOf("y", "g1", "s2", "g2"), problems.map { it.slotId })
        assertEquals(emptyList<DraftProblem>(), draftProblems(null, r))
    }

    @Test fun ruleFindingOpensThePlacedSlotOnItsDate() {
        val r = roster(slot("empty", "2027-01-05", "2027-01-05T00:00:00Z"), slot("placed", "2027-01-05", "2027-01-05T08:00:00Z", assigned = true), slot("other", "2027-01-06", assigned = true))
        assertEquals("placed", slotOnDate(r, "2027-01-05"))
        assertEquals("empty", slotOnDate(roster(slot("empty", "2027-01-05")), "2027-01-05"))
        assertNull(slotOnDate(r, "2027-01-09"))
        assertNull(slotOnDate(r, null))
        val problems = draftProblems(check(blocking = listOf(RuleDiagnosticDto("MAX_CONSECUTIVE", "HARD", "연속 근무가 너무 길어요.", "2027-01-05"))), r)
        assertEquals("placed", problems.single().slotId)
    }

    @Test fun nextProblemWrapsAndStopsWhenNothingElseIsLeft() {
        val problems = draftProblems(check(general = listOf(item("a", "2027-01-01", "UNFILLED_SLOT"), item("b", "2027-01-02", "UNFILLED_SLOT"))), null)
        assertEquals("b", nextProblemSlot(problems, "a"))
        assertEquals("a", nextProblemSlot(problems, "b"))
        assertEquals("a", nextProblemSlot(problems, "other"))
        assertNull(nextProblemSlot(problems.take(1), "a"))
        assertNull(nextProblemSlot(emptyList(), null))
    }

    @Test fun labelsHideInternalFormats() {
        assertEquals("1월 1일 (금)", draftDayLabel("2027-01-01"))
        assertEquals("2027년 1월", draftMonthLabel("2027-01"))
        assertEquals("2026-12", moveDraftMonth("2027-01", -1))
        assertEquals("2028-01", moveDraftMonth("2027-12", 1))
        assertEquals("bad", draftDayLabel("bad"))
    }
}
