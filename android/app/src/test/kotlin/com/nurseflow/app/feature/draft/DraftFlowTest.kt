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

    @Test fun calendarMarksRuleDaysThenShortDaysAndExplainsEachSlot() {
        val senior = slot("s", "2027-01-02").copy(seniorRequired = true, startAt = "2027-01-02T08:00:00Z")
        val r = roster(slot("a", "2027-01-01", assigned = true), slot("b", "2027-01-02"), senior, slot("c", "2027-01-03", assigned = true))
        val affected = listOf(AffectedAssignmentDto("c", "2027-01-03", "D", "n-1", null, listOf(RuleDiagnosticDto("REST", "ERROR", "휴식 시간이 부족해요."))))
        val problems = draftProblems(check(general = listOf(item("b", "2027-01-02", "UNFILLED_SLOT"))), r, affected)
        assertEquals(mapOf("2027-01-01" to DayMark.OK, "2027-01-02" to DayMark.SHORT, "2027-01-03" to DayMark.RULE), dayMarks(r, problems))
        // Senior slot first; the check's message when it names the slot, a plain reason otherwise.
        assertEquals(listOf("s" to "선임 자격자가 아직 배치되지 않았어요.", "b" to "빈 칸"), dayShortages(r, problems, "2027-01-02").map { it.slot.slotId to it.reason })
        assertEquals(listOf("c" to "휴식 시간이 부족해요."), dayShortages(r, problems, "2027-01-03").map { it.slot.slotId to it.reason })
        assertTrue(dayShortages(r, problems, "2027-01-01").isEmpty())
    }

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
        val rule = RuleDiagnosticDto("REST_AFTER_NIGHT", "HARD", "Night 다음 날에는 휴식이 필요합니다.", "2027-01-03")
        val problems = draftProblems(check(
            blocking = listOf(rule),
            general = listOf(item("g2", "2027-01-02", "UNFILLED_SLOT"), item("g1", "2027-01-01", "UNFILLED_SLOT")),
            senior = listOf(item("s2", "2027-01-02", "SENIOR_UNFILLED")),
        ), r, listOf(AffectedAssignmentDto("x", "2027-01-03", "D", "n-1", "가상 간호사 하나", listOf(rule))))
        assertEquals(listOf(ProblemKind.RULE, ProblemKind.GENERAL, ProblemKind.SENIOR, ProblemKind.GENERAL), problems.map { it.kind })
        assertEquals(listOf("x", "g1", "s2", "g2"), problems.map { it.slotId })
        assertEquals(emptyList<DraftProblem>(), draftProblems(null, r))
    }

    @Test fun aDateAloneNeverMarksASlot() {
        val r = roster(slot("x", "2027-01-03", assigned = true), slot("y", "2027-01-03", assigned = true))
        val rule = RuleDiagnosticDto("REST_DAY_CONFLICT", "HARD", "연차와 겹쳐요.", "2027-01-03")
        // The server names only y; x on the same date is not a rule problem.
        val affected = listOf(AffectedAssignmentDto("y", "2027-01-03", "D", "n-2", null, listOf(rule)))
        assertEquals(listOf("y"), draftProblems(check(blocking = listOf(rule)), r, affected).map { it.slotId })
        // Without the server's slots nothing is marked.
        assertTrue(draftProblems(check(blocking = listOf(rule)), r, null).isEmpty())
        assertEquals("y", slotForViolation(affected, rule))
        assertNull(slotForViolation(affected, rule.copy(code = "OTHER")))
        assertNull(slotForViolation(null, rule))
        assertNull(slotForViolation(affected, rule.copy(affectedDate = null)))
    }

    private fun off(id: String, nurse: String, date: String, status: String) = OffRequest(id, nurse, date, status, "NURSE", "2027-01-01T00:00:00Z", afterDeadline = false)

    @Test fun preferredDaysOffAgainstTheDraft() {
        val r = roster(slot("s1", "2027-01-03", assigned = true), slot("s2", "2027-01-04"))
        val offs = listOf(off("kept", "n-1", "2027-01-02", "SUBMITTED"), off("broken", "n-1", "2027-01-03", "SUBMITTED"),
            off("rejected", "n-1", "2027-01-03", "REJECTED"), off("empty", "n-1", "2027-01-04", "SUBMITTED"), off("hard", "n-1", "2027-01-03", "CONFIRMED"))
        assertEquals(listOf("hard", "broken"), unmetOffRequests(offs, r).map { it.request.requestId })
        assertEquals(listOf("kept", "broken", "empty"), pendingOffRequests(offs).map { it.requestId })
        assertTrue(unmetOffRequests(null, r).isEmpty())
    }

    @Test fun dayTotalsPerShiftInDayEveningNightOrder() {
        val n = slot("n", "2027-01-03", assigned = true).copy(shiftCode = "N", shiftKind = "NIGHT")
        val d1 = slot("d1", "2027-01-03", assigned = true)
        val d2 = slot("d2", "2027-01-03")
        assertEquals(listOf(DayTotal("D", 1, 2), DayTotal("N", 1, 1)), dayTotals(listOf(n, d1, d2), "2027-01-03"))
        assertTrue(dayTotals(listOf(n), "2027-01-09").isEmpty())
    }

    @Test fun blockingReasonsWithoutASlotStayListedBesideLinkedOnes() {
        val linked = RuleDiagnosticDto("REST_DAY_CONFLICT", "HARD", "연차와 겹쳐요.", "2027-01-03")
        // A rest-day conflict against the next published month names no slot in this draft.
        val adjacent = RuleDiagnosticDto("MIN_REST_ACROSS_MONTH", "HARD", "다음 달 첫 근무와 휴식 시간이 부족해요.", "2027-01-31")
        val affected = listOf(AffectedAssignmentDto("y", "2027-01-03", "D", "n-2", null, listOf(linked)))
        val c = check(blocking = listOf(linked, adjacent))
        assertEquals(listOf(adjacent), unlinkedBlocking(c, affected))
        assertEquals(listOf(linked, adjacent), unlinkedBlocking(c, null))
        assertTrue(unlinkedBlocking(null, affected).isEmpty())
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

    @Test fun changedFromPublishedComparesByDateShiftAndTeamNotSlotId() {
        fun placed(id: String, date: String, nurse: String) = slot(id, date).copy(status = "FILLED", assignment = SlotAssignmentDto(nurse, "가상 $nurse", false))
        val published = listOf(placed("p-a", "2027-01-01", "n-1"), placed("p-b", "2027-01-01", "n-2"), placed("p-c", "2027-01-02", "n-1"))
        // Same nurses on day 1 in other slot ids; day 2 lost n-1 and gained nobody.
        val draft = roster(placed("a", "2027-01-01", "n-2"), placed("b", "2027-01-01", "n-1"), slot("c", "2027-01-02"))
        assertEquals(setOf("c"), changedFromPublished(draft, published))
        val swapped = roster(placed("a", "2027-01-01", "n-3"), placed("b", "2027-01-01", "n-1"), placed("c", "2027-01-02", "n-1"))
        assertEquals(setOf("a"), changedFromPublished(swapped, published))
        assertTrue(changedFromPublished(draft, null).isEmpty())
    }
}
