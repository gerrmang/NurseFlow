package com.nurseflow.app.feature.schedule

import com.nurseflow.app.core.network.*
import java.time.DayOfWeek
import java.time.YearMonth

/**
 * The month's demand as the web's 팀별 기본 인원 table: one usual count per team and shift ("매일"), an optional
 * weekend/holiday count, and per-date exceptions. The server expands it into the month's slots; these helpers only
 * show the admin what the save will do.
 */
object DemandPlanModel {
    const val MAX_COUNT = 100
    const val MAX_SLOTS = 10_000

    fun dates(month: String): List<String> {
        val ym = YearMonth.parse(month)
        return (1..ym.lengthOfMonth()).map { ym.atDay(it).toString() }
    }

    /** Weekends plus public and ward rest days; a ward workday entry wins over the rest, as on the server. */
    fun offDays(month: String, calendar: HolidayCalendar?): Set<String> {
        val off = dates(month).filter { java.time.LocalDate.parse(it).dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }.toMutableSet()
        calendar?.publicHolidays?.forEach { off += it.date }
        calendar?.days?.forEach { if (it.kind == "WARD_WORKDAY") off -= it.date else off += it.date }
        return off
    }

    /**
     * What the editor opens with: the draft's saved plan, else (a draft saved before plans existed) its slots as
     * date exceptions, else the ward's saved defaults, else zero for every team and active D/E/N shift.
     */
    fun initial(saved: DemandPlan?, template: DemandTemplate?, slots: List<ScheduleSlot>, teams: List<AdminTeam>, shifts: List<ScheduleShift>): DemandPlan {
        fun complete(plan: DemandPlan): DemandPlan {
            val active = shifts.filter { it.active && it.kind != "OTHER" }
            val teamIds: List<String?> = teams.map { it.teamId }.ifEmpty { listOf(null) }
            val keys = plan.rows.map { it.teamId to it.shiftTypeId }.toSet()
            return plan.copy(rows = plan.rows + teamIds.flatMap { team -> active.filter { (team to it.shiftTypeId) !in keys }.map { DemandRow(team, it.shiftTypeId, 0) } })
        }
        if (saved != null && saved.rows.isNotEmpty()) return complete(saved)
        if (slots.isNotEmpty()) {
            val rows = mutableListOf<DemandRow>()
            val overrides = mutableListOf<DemandOverride>()
            for (slot in slots) {
                if (rows.none { it.teamId == slot.teamId && it.shiftTypeId == slot.shiftTypeId }) rows += DemandRow(slot.teamId, slot.shiftTypeId, 0, null)
                val at = overrides.indexOfFirst { it.date == slot.date && it.teamId == slot.teamId && it.shiftTypeId == slot.shiftTypeId }
                if (at < 0) overrides += DemandOverride(slot.date, slot.teamId, slot.shiftTypeId, 1)
                else overrides[at] = overrides[at].copy(requiredCount = overrides[at].requiredCount + 1)
            }
            return complete(DemandPlan(rows, overrides))
        }
        if (template != null && template.rows.isNotEmpty()) return complete(DemandPlan(template.rows, emptyList()))
        return complete(DemandPlan(emptyList(), emptyList()))
    }

    fun baseline(row: DemandRow, date: String, off: Set<String>): Int = if (date in off) row.offdayCount ?: row.requiredCount else row.requiredCount

    fun countOn(plan: DemandPlan, row: DemandRow, date: String, off: Set<String>): Int =
        plan.overrides.firstOrNull { it.date == date && it.teamId == row.teamId && it.shiftTypeId == row.shiftTypeId }?.requiredCount ?: baseline(row, date, off)

    fun total(plan: DemandPlan, month: String, off: Set<String>): Int = dates(month).sumOf { d -> plan.rows.sumOf { countOn(plan, it, d, off) } }

    /** Why the plan cannot be saved, or null. */
    fun invalid(plan: DemandPlan, month: String, off: Set<String>): String? {
        val counts = plan.rows.flatMap { listOfNotNull(it.requiredCount, it.offdayCount) } + plan.overrides.map { it.requiredCount }
        if (counts.any { it !in 0..MAX_COUNT }) return "필요 인원은 0~${MAX_COUNT}명으로 입력해 주세요."
        if (total(plan, month, off) > MAX_SLOTS) return "월 전체 필요 인원은 ${"%,d".format(MAX_SLOTS)}칸 이내로 입력해 주세요."
        return null
    }

    data class Change(val date: String, val row: DemandRow, val before: Int, val after: Int)

    /** Dates and rows whose count differs from the draft's current slots. */
    fun changes(plan: DemandPlan, month: String, off: Set<String>, slots: List<ScheduleSlot>): List<Change> = dates(month).flatMap { date ->
        val rows = (plan.rows + slots.map { DemandRow(it.teamId, it.shiftTypeId, 0) }).distinctBy { it.teamId to it.shiftTypeId }
        rows.map { row ->
            val present = plan.rows.any { it.teamId == row.teamId && it.shiftTypeId == row.shiftTypeId }
            Change(date, row, slots.count { it.date == date && it.teamId == row.teamId && it.shiftTypeId == row.shiftTypeId }, if (present) countOn(plan, row, date, off) else 0)
        }
    }.filter { it.before != it.after }

    /** Filled slots in a cell whose count goes down: the admin picks which of them to release. */
    fun releasable(changes: List<Change>, slots: List<ScheduleSlot>): List<ScheduleSlot> = slots.filter { s ->
        s.assignment != null && changes.any { c -> c.after < c.before && c.date == s.date && c.row.teamId == s.teamId && c.row.shiftTypeId == s.shiftTypeId }
    }

    /** Keep editable rows and date exceptions; rows absent from the defaults start at zero. */
    fun withDefaults(plan: DemandPlan, template: DemandTemplate): DemandPlan {
        val rows = template.rows.toMutableList()
        for (row in plan.rows) if (rows.none { it.teamId == row.teamId && it.shiftTypeId == row.shiftTypeId })
            rows += row.copy(requiredCount = 0, offdayCount = null)
        return plan.copy(rows = rows)
    }

    fun setOverride(plan: DemandPlan, date: String, row: DemandRow, count: Int): DemandPlan = plan.copy(overrides =
        plan.overrides.filterNot { it.date == date && it.teamId == row.teamId && it.shiftTypeId == row.shiftTypeId } + DemandOverride(date, row.teamId, row.shiftTypeId, count))
}
