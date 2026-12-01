package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.AffectedAssignmentDto
import com.nurseflow.app.core.network.ConfirmationCheckDto
import com.nurseflow.app.core.network.RuleDiagnosticDto
import com.nurseflow.app.core.network.DraftRoster
import java.time.LocalDate
import java.time.YearMonth

/** The same five steps as the web roster flow. Android picks up at reviewing a draft made on the web. */
val draftSteps = listOf("대상 월", "준비 확인", "자동배치", "문제 칸 수정", "확정·공개")

/**
 * 0-based step read from the loaded state: no draft or no demand → preparation (done on the web),
 * demand but nobody placed → auto placement, anyone placed → fixing problem slots, then publishing.
 */
fun draftStep(roster: DraftRoster?, running: Boolean, confirming: Boolean, published: Boolean): Int = when {
    published -> draftSteps.size
    roster == null || roster.slots.isEmpty() -> 1
    running || roster.slots.none { it.assignment != null } -> 2
    confirming -> 4
    else -> 3
}

enum class ProblemKind { RULE, SENIOR, GENERAL }

/** One thing to look at before publishing. A rule problem is a placed slot the server names as breaking a rule. */
data class DraftProblem(val kind: ProblemKind, val date: String, val slotId: String?, val shiftCode: String?, val teamId: String?, val message: String)

/**
 * Rule violations first (they block publishing), one per slot in [affected] as the server names it; a date alone
 * never marks a slot. Then empty slots by date with senior gaps first on each date.
 */
fun draftProblems(check: ConfirmationCheckDto?, roster: DraftRoster?, affected: List<AffectedAssignmentDto>? = null): List<DraftProblem> {
    if (check == null) return emptyList()
    val teamOf = { id: String -> roster?.slots?.firstOrNull { it.slotId == id }?.teamId }
    val rules = affected.orEmpty().map { a -> DraftProblem(ProblemKind.RULE, a.date, a.slotId, a.shiftCode, teamOf(a.slotId), a.violations.joinToString(" ") { it.message }) }
        .sortedBy { it.date }
    val slots = check.seniorUnfilled.items.map { DraftProblem(ProblemKind.SENIOR, it.date, it.slotId, it.shiftCode, it.teamId, it.message) } +
        check.generalUnfilled.items.map { DraftProblem(ProblemKind.GENERAL, it.date, it.slotId, it.shiftCode, it.teamId, it.message) }
    return rules + slots.sortedWith(compareBy<DraftProblem> { it.date }.thenBy { it.kind.ordinal })
}

/** The slot the server names for a blocking or refused reason: same date and rule code. Null when none does. */
fun slotForViolation(affected: List<AffectedAssignmentDto>?, d: RuleDiagnosticDto): String? {
    val date = d.affectedDate ?: return null
    return affected.orEmpty().firstOrNull { a -> a.date == date && a.violations.any { it.code == d.code } }?.slotId
}

/** Blocking reasons the server reported that no affected slot accounts for; all of them while slots are unknown. */
fun unlinkedBlocking(check: ConfirmationCheckDto?, affected: List<AffectedAssignmentDto>?): List<RuleDiagnosticDto> =
    check?.blockingViolations.orEmpty().filter { slotForViolation(affected, it) == null }

/** The problem after [slotId] in the list, wrapping around; null when nothing else is left. */
fun nextProblemSlot(problems: List<DraftProblem>, slotId: String?): String? {
    val ids = problems.mapNotNull { it.slotId }.distinct()
    if (ids.isEmpty()) return null
    val next = ids[(ids.indexOf(slotId) + 1).mod(ids.size)]
    return next.takeIf { it != slotId }
}

private val weekdays = listOf("월", "화", "수", "목", "금", "토", "일")
/** "12월 9일 (수)"; an unreadable date is shown as it came. */
fun draftDayLabel(date: String): String = runCatching {
    val d = LocalDate.parse(date)
    "${d.monthValue}월 ${d.dayOfMonth}일 (${weekdays[d.dayOfWeek.value - 1]})"
}.getOrDefault(date)
/** "2027년 1월" */
fun draftMonthLabel(month: String): String = runCatching { YearMonth.parse(month).let { "${it.year}년 ${it.monthValue}월" } }.getOrDefault(month)
fun moveDraftMonth(month: String, by: Long): String = runCatching { YearMonth.parse(month).plusMonths(by).toString() }.getOrDefault(month)
