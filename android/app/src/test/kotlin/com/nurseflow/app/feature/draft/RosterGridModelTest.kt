package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.*
import org.junit.Assert.*
import org.junit.Test

class RosterGridModelTest {
    private fun slot(id: String, date: String, code: String, kind: String, nurse: String? = null, team: String? = null, senior: Boolean = false) =
        DraftSlot(id, date, "t-$code", code, kind, "${date}T00:00:00Z", "${date}T08:00:00Z", team, senior, if (nurse != null) "FILLED" else "UNFILLED",
            nurse?.let { SlotAssignmentDto(it, it, false) })

    @Test fun ordersCodesDayEveningNight() {
        assertEquals(listOf("D", "E", "N"), RosterGridModel.codes(listOf(slot("a", "2027-01-01", "N", "NIGHT"), slot("b", "2027-01-01", "D", "DAY"), slot("c", "2027-01-01", "E", "EVENING"))))
    }

    @Test fun cellShowsShiftThenRestThenLeave() {
        val slots = listOf(slot("a", "2027-01-01", "D", "DAY", "n-1"))
        val rests = listOf(DraftRestDay("n-1", "2027-01-02", "OF"))
        // Leave from 2 Jan 00:00 to 4 Jan 00:00 in Seoul; a half-day on the 5th.
        val leave = RosterGridModel.leave(listOf(DraftAbsence("x", "n-1", "APPROVED_LEAVE", "2027-01-01T15:00:00Z", "2027-01-03T15:00:00Z"),
            DraftAbsence("y", "n-1", "APPROVED_HALF_DAY", "2027-01-05T00:00:00Z", "2027-01-05T04:00:00Z")), "Asia/Seoul")
        assertEquals("D", RosterGridModel.cell(slots, rests, leave, "n-1", "2027-01-01"))
        assertEquals("OF", RosterGridModel.cell(slots, rests, leave, "n-1", "2027-01-02"))
        assertEquals("VY", RosterGridModel.cell(slots, rests, leave, "n-1", "2027-01-03"))
        assertNull(RosterGridModel.cell(slots, rests, leave, "n-1", "2027-01-04"))
        assertEquals("반차", RosterGridModel.cell(slots, rests, leave, "n-1", "2027-01-05"))
    }

    @Test fun picksAnEmptySlotOfTheNursesTeamFirstAndASeniorSlotLast() {
        val slots = listOf(slot("x", "2027-01-01", "E", "EVENING", team = "t-b"), slot("s", "2027-01-01", "E", "EVENING", team = "t-a", senior = true),
            slot("y", "2027-01-01", "E", "EVENING", team = "t-a"), slot("z", "2027-01-01", "E", "EVENING", "n-9", "t-a"))
        assertEquals("y", RosterGridModel.pickOpenSlot(slots, "2027-01-01", "E", "t-a")?.slotId)
        assertEquals("x", RosterGridModel.pickOpenSlot(slots, "2027-01-01", "E", "t-b")?.slotId)
        assertNull(RosterGridModel.pickOpenSlot(slots, "2027-01-01", "N", "t-a"))
        assertEquals(1 to 4, RosterGridModel.coverage(slots, "2027-01-01", "E"))
        assertEquals("t-a", RosterGridModel.homeTeam(slots, "n-9"))
    }
}
