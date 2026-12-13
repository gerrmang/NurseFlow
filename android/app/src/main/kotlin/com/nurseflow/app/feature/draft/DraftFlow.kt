package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.AffectedAssignmentDto
import com.nurseflow.app.core.network.ConfirmationCheckDto
import com.nurseflow.app.core.network.RuleDiagnosticDto
import com.nurseflow.app.core.network.DraftRoster
import com.nurseflow.app.core.network.DraftSlot
import com.nurseflow.app.core.network.OffRequest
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

/** Undecided preferred days off, by date then nurse, for the readiness step. */
fun pendingOffRequests(requests: List<OffRequest>?): List<OffRequest> =
    requests.orEmpty().filter { it.status == "SUBMITTED" }.sortedWith(compareBy({ it.date }, { it.nurseId }))

/** A preferred day off the draft does not keep: the nurse is placed on that date. */
data class UnmetOff(val request: OffRequest, val slot: DraftSlot)

/**
 * Computed from the draft as it is (the placement engine is not asked). A confirmed one is listed first; a nurse's late
 * request still awaiting the admin is left out, as placing does not honor it.
 */
fun unmetOffRequests(requests: List<OffRequest>?, roster: DraftRoster?): List<UnmetOff> {
    val slots = roster?.slots.orEmpty()
    return requests.orEmpty().filter { it.holdsDate && !it.awaitingException }.mapNotNull { r ->
        slots.firstOrNull { it.date == r.date && it.assignment?.nurseId == r.nurseId }?.let { UnmetOff(r, it) }
    }.sortedWith(compareBy<UnmetOff>({ if (it.request.status == "CONFIRMED") 0 else 1 }, { it.request.date }, { it.slot.slotId }))
}

/** One date's placed/required count per shift code, day → evening → night. */
data class DayTotal(val code: String, val assigned: Int, val required: Int)
private val kindRank = mapOf("DAY" to 0, "EVENING" to 1, "NIGHT" to 2)
fun dayTotals(slots: List<DraftSlot>, date: String): List<DayTotal> =
    slots.filter { it.date == date }.groupBy { it.shiftCode }.entries
        .sortedWith(compareBy({ kindRank[it.value.first().shiftKind] ?: 3 }, { it.key }))
        .map { (code, list) -> DayTotal(code, list.count { it.assignment != null }, list.size) }

/**
 * Slots of a revision draft that differ from the published roster nurses see now, compared per date, shift type and
 * team (the copy has its own slot ids). A placed slot differs when its nurse was not in that group in the published
 * roster; an empty slot differs when someone published there is no longer placed in the group.
 */
fun changedFromPublished(draft: DraftRoster?, published: List<DraftSlot>?): Set<String> {
    if (draft == null || published == null) return emptySet()
    fun key(s: DraftSlot) = Triple(s.date, s.shiftTypeId, s.teamId)
    val before = published.groupBy(::key).mapValues { (_, list) -> list.mapNotNull { it.assignment?.nurseId }.toSet() }
    return draft.slots.groupBy(::key).flatMap { (k, list) ->
        val was = before[k].orEmpty()
        val now = list.mapNotNull { it.assignment?.nurseId }.toSet()
        val someoneLeft = (was - now).isNotEmpty()
        list.filter { s -> s.assignment?.let { it.nurseId !in was } ?: someoneLeft }.map { it.slotId }
    }.toSet()
}

/** How a date stands on the review calendar: a placed slot breaks a rule, a slot is empty, or all is filled. */
enum class DayMark { RULE, SHORT, OK }

/** Calendar mark per date of [roster]: rule problems first, then empty slots. Dates without slots are absent. */
fun dayMarks(roster: DraftRoster?, problems: List<DraftProblem>): Map<String, DayMark> {
    val rules = problems.filter { it.kind == ProblemKind.RULE }.map { it.date }.toSet()
    return roster?.slots.orEmpty().groupBy { it.date }.mapValues { (date, slots) ->
        when { date in rules -> DayMark.RULE; slots.any { it.assignment == null } -> DayMark.SHORT; else -> DayMark.OK }
    }
}

/** One empty or rule-breaking slot of a date with the reason to show when the admin taps that date. */
data class DayShortage(val slot: DraftSlot, val reason: String)

/**
 * What to fix on [date]: rule problems on placed slots, then empty slots with senior ones first. The reason is the
 * server's message from the review check; an empty slot the check does not name yet gets a plain explanation.
 */
fun dayShortages(roster: DraftRoster?, problems: List<DraftProblem>, date: String): List<DayShortage> {
    val slots = roster?.slots.orEmpty().filter { it.date == date }
    val byId = problems.filter { it.date == date && it.slotId != null }.groupBy { it.slotId!! }
    val rules = slots.filter { s -> byId[s.slotId]?.any { it.kind == ProblemKind.RULE } == true }
        .map { s -> DayShortage(s, byId[s.slotId]!!.filter { it.kind == ProblemKind.RULE }.joinToString(" ") { it.message }) }
    val empty = slots.filter { it.assignment == null }
        .sortedWith(compareBy<DraftSlot>({ !it.seniorRequired }, { it.startAt }, { it.shiftCode }, { it.slotId }))
        .map { s ->
            val message = byId[s.slotId]?.firstOrNull { it.kind != ProblemKind.RULE }?.message
            DayShortage(s, message ?: if (s.seniorRequired) "선임 자격자가 아직 배치되지 않았어요." else "필요 인원보다 배치된 간호사가 적어요.")
        }
    return rules + empty
}
