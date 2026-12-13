package com.nurseflow.roster.domain.rule

import com.nurseflow.roster.domain.model.RosterRestDay
import com.nurseflow.roster.domain.model.RuleSeverity
import com.nurseflow.roster.domain.model.RuleViolation
import com.nurseflow.roster.domain.model.ShiftAssignment
import java.time.LocalDate
import java.util.NavigableSet
import java.util.TreeSet
import java.util.UUID

/**
 * Policy and known days for the current draft and the connected run of active published months.
 *
 * Only recorded OF/SOF days break a block. Automatic placement passes [openDays] (the draft month): there a date the
 * nurse does not work and could rest on (not in [noRestDays], e.g. approved annual leave) also breaks a block,
 * because the run records an OF on such a date wherever the block needs one ([offDaysNeeded]).
 */
class ConsecutiveWorkRule(
    private val maxWorkDays: Int,
    private val coveredDays: ClosedRange<LocalDate>,
    restDays: Collection<RosterRestDay>,
    private val openDays: ClosedRange<LocalDate>? = null,
    private val noRestDays: Map<UUID, Set<LocalDate>> = emptyMap(),
) {
    private val restsByNurse: Map<UUID, NavigableSet<LocalDate>> = restDays.filter { it.date in coveredDays }.groupBy { it.nurseId }
        .mapValues { (_, rests) -> rests.mapTo(TreeSet()) { it.date } }

    fun validate(candidate: ShiftAssignment, assignments: Collection<ShiftAssignment>): RuleViolation? {
        val date = candidate.shiftDate
        require(date in coveredDays)
        val rests = restsByNurse[candidate.nurseId]
        if (rests?.contains(date) == true) return RuleViolation(
            "REST_DAY_ASSIGNMENT_CONFLICT", RuleSeverity.HARD, "휴식일에는 근무를 배정할 수 없습니다.", date,
        )
        val block = restBoundaries(date, rests)
        val worked = assignments.asSequence().filter { it.nurseId == candidate.nurseId && it.shiftDate in block }
            .mapTo(TreeSet()) { it.shiftDate }.apply { add(date) }
        if (openDays == null) return if (worked.size > maxWorkDays) limitViolation(date) else null
        val noRest = noRestDays[candidate.nurseId].orEmpty()
        fun gap(day: LocalDate) = day in openDays && day !in worked && day !in noRest
        // Working days reachable from the candidate without crossing a date that can hold an OF.
        var count = 1
        var day = date.minusDays(1)
        while (day >= block.start && !gap(day)) { if (day in worked) count++; day = day.minusDays(1) }
        day = date.plusDays(1)
        while (day <= block.endInclusive && !gap(day)) { if (day in worked) count++; day = day.plusDays(1) }
        return if (count > maxWorkDays) limitViolation(date) else null
    }

    /**
     * The fewest OF days that make every block of [nurseId] fit the limit under recorded rests only, each placed as late
     * as possible on a date of [openDays] the nurse neither works nor is kept from resting. Assumes placement checked
     * with [openDays]; a block that cannot be split is left as it is (final validation then reports it).
     */
    fun offDaysNeeded(nurseId: UUID, assignments: Collection<ShiftAssignment>): List<LocalDate> {
        val open = openDays ?: return emptyList()
        val rests = restsByNurse[nurseId].orEmpty()
        val worked = assignments.asSequence().filter { it.nurseId == nurseId && it.shiftDate in coveredDays }.mapTo(TreeSet()) { it.shiftDate }
        val noRest = noRestDays[nurseId].orEmpty()
        val offs = mutableListOf<LocalDate>()
        var blockWork = TreeSet<LocalDate>()
        var lastGap: LocalDate? = null
        var day = coveredDays.start
        while (day <= coveredDays.endInclusive) {
            when {
                day in rests -> { blockWork = TreeSet(); lastGap = null }
                day in worked -> {
                    blockWork += day
                    if (blockWork.size > maxWorkDays && lastGap != null) {
                        offs += lastGap
                        blockWork = TreeSet(blockWork.tailSet(lastGap, false))
                        lastGap = null
                    }
                }
                day in open && day !in noRest -> lastGap = day
            }
            day = day.plusDays(1)
        }
        return offs
    }

    /**
     * A newly published month can connect two previously disjoint published runs even for a
     * nurse with no shift in this draft. Only blocks spanning this month can be newly affected.
     */
    fun bridgedViolation(month: ClosedRange<LocalDate>, assignments: Collection<ShiftAssignment>): RuleViolation? {
        val neighboring = assignments.asSequence()
            .filter { it.shiftDate in coveredDays && it.shiftDate !in month }
            .groupBy { it.nurseId }
        for ((nurse, shifts) in neighboring) {
            val rests = restsByNurse[nurse]
            if (rests?.ceiling(month.start)?.let { it <= month.endInclusive } == true) continue
            val block = restBoundaries(month.start, rests)
            val dates = shifts.asSequence().map { it.shiftDate }.filter { it in block }.toSet()
            if (dates.size > maxWorkDays && dates.any { it < month.start } && dates.any { it > month.endInclusive }) {
                return limitViolation(month.start)
            }
        }
        return null
    }

    private fun restBoundaries(date: LocalDate, rests: NavigableSet<LocalDate>?): ClosedRange<LocalDate> {
        val start = rests?.lower(date)?.plusDays(1) ?: coveredDays.start
        val end = rests?.higher(date)?.minusDays(1) ?: coveredDays.endInclusive
        return start..end
    }

    private fun limitViolation(date: LocalDate) = RuleViolation(
        "CONSECUTIVE_WORK_LIMIT", RuleSeverity.HARD, "휴식일 사이에 근무할 수 있는 최대 일수는 ${maxWorkDays}일입니다.", date,
    )
}
