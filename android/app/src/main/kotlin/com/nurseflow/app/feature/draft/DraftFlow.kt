package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.ConfirmationCheckDto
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

/** One thing to look at before publishing. Rule violations carry only a date; the slot is the first placed one on that date. */
data class DraftProblem(val kind: ProblemKind, val date: String, val slotId: String?, val shiftCode: String?, val teamId: String?, val message: String)

/** Rule violations first (they block publishing), then empty slots by date with senior gaps first on each date. */
fun draftProblems(check: ConfirmationCheckDto?, roster: DraftRoster?): List<DraftProblem> {
    if (check == null) return emptyList()
    val rules = check.blockingViolations.map { d ->
        val date = d.affectedDate.orEmpty()
        DraftProblem(ProblemKind.RULE, date, slotOnDate(roster, date), null, null, d.message)
    }
    val slots = check.seniorUnfilled.items.map { DraftProblem(ProblemKind.SENIOR, it.date, it.slotId, it.shiftCode, it.teamId, it.message) } +
        check.generalUnfilled.items.map { DraftProblem(ProblemKind.GENERAL, it.date, it.slotId, it.shiftCode, it.teamId, it.message) }
    return rules + slots.sortedWith(compareBy<DraftProblem> { it.date }.thenBy { it.kind.ordinal })
}

/** The slot to open for a date-only finding: the earliest placed slot on that date, else the earliest slot. */
fun slotOnDate(roster: DraftRoster?, date: String?): String? {
    val day = roster?.slots?.filter { it.date == date }.orEmpty().sortedWith(compareBy({ it.startAt }, { it.slotId }))
    return (day.firstOrNull { it.assignment != null } ?: day.firstOrNull())?.slotId
}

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
