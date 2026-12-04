package com.nurseflow.app.feature.schedule

import com.nurseflow.app.core.network.*
import org.junit.Assert.*
import org.junit.Test

class DemandPlanModelTest {
    private val month = "2026-11"
    private val off = DemandPlanModel.offDays(month, null)
    private val shift = ScheduleShift("s1", "D", "가상 Day", "DAY", "07:00", "15:00", false, 0, 480, 480, 480, true)
    private fun slot(id: String, date: String, filled: Boolean = false, locked: Boolean = false) =
        ScheduleSlot(id, date, "s1", "D", if (filled) "FILLED" else "UNFILLED", "t1", false, if (filled) ScheduleAssignment("n1", "가상 간호사", locked) else null)

    @Test fun weekendsAreOffAndWardWorkdayWins() {
        assertTrue("2026-11-01" in off); assertFalse("2026-11-02" in off)
        val calendar = HolidayCalendar(month, listOf(HolidayDay("2026-11-07", "WARD_WORKDAY"), HolidayDay("2026-11-10", "WARD_REST_DAY")), listOf(HolidayDay("2026-11-03", "PUBLIC_HOLIDAY")),
            HolidaySource(false, null), HolidayTarget(month, 30, 9, 1, 1, 1, 10, 20, 480, 9600), 1)
        val days = DemandPlanModel.offDays(month, calendar)
        assertTrue("2026-11-03" in days); assertTrue("2026-11-10" in days); assertFalse("2026-11-07" in days)
    }

    @Test fun initialPrefersSavedPlanThenSlotsThenDefaultsThenZeroes() {
        val teams = listOf(AdminTeam("t1", "가상 A팀", 1))
        val saved = DemandPlan(listOf(DemandRow("t1", "s1", 3)), emptyList())
        assertEquals(saved, DemandPlanModel.initial(saved, null, listOf(slot("a", "2026-11-02")), teams, listOf(shift)))
        val fromSlots = DemandPlanModel.initial(null, null, listOf(slot("a", "2026-11-02"), slot("b", "2026-11-02")), teams, listOf(shift))
        assertEquals(listOf(DemandOverride("2026-11-02", "t1", "s1", 2)), fromSlots.overrides)
        val template = DemandTemplate(1, listOf(DemandRow("t1", "s1", 4, 2)))
        assertEquals(template.rows, DemandPlanModel.initial(null, template, emptyList(), teams, listOf(shift)).rows)
        assertEquals(listOf(DemandRow("t1", "s1", 0)), DemandPlanModel.initial(null, null, emptyList(), teams, listOf(shift)).rows)
    }

    @Test fun countsUseWeekendCountAndExceptions() {
        val row = DemandRow("t1", "s1", 3, 1)
        val plan = DemandPlanModel.setOverride(DemandPlan(listOf(row), emptyList()), "2026-11-02", row, 5)
        assertEquals(1, DemandPlanModel.countOn(plan, row, "2026-11-01", off))
        assertEquals(5, DemandPlanModel.countOn(plan, row, "2026-11-02", off))
        assertEquals(3, DemandPlanModel.countOn(plan, row, "2026-11-03", off))
        // 21 weekdays (one at 5) and 9 weekend days.
        assertEquals(20 * 3 + 5 + 9 * 1, DemandPlanModel.total(plan, month, off))
        assertNull(DemandPlanModel.invalid(plan, month, off))
        assertNotNull(DemandPlanModel.invalid(plan.copy(rows = listOf(row.copy(requiredCount = 101))), month, off))
    }

    @Test fun onlyFilledSlotsInShrinkingCellsAreReleasable() {
        val slots = listOf(slot("a", "2026-11-02", filled = true), slot("b", "2026-11-03", filled = true), slot("c", "2026-11-03"))
        val plan = DemandPlan(listOf(DemandRow("t1", "s1", 0)), listOf(DemandOverride("2026-11-03", "t1", "s1", 2)))
        val changes = DemandPlanModel.changes(plan, month, off, slots)
        assertEquals(listOf("2026-11-02"), changes.map { it.date })
        assertEquals(listOf("a"), DemandPlanModel.releasable(changes, slots).map { it.slotId })
    }

    @Test fun defaultsKeepRowsThatExceptionsStillUse() {
        val plan = DemandPlan(listOf(DemandRow("t2", "s1", 2)), listOf(DemandOverride("2026-11-02", "t2", "s1", 1)))
        val next = DemandPlanModel.withDefaults(plan, DemandTemplate(1, listOf(DemandRow("t1", "s1", 3))))
        assertEquals(listOf(DemandRow("t1", "s1", 3), DemandRow("t2", "s1", 0)), next.rows)
        assertEquals(plan.overrides, next.overrides)
    }
}
