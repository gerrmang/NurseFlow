package com.nurseflow.app.feature.roster

import androidx.lifecycle.ViewModel
import com.nurseflow.app.core.network.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class RosterMode { MINE, WARD }

/** One own shift; [start] and [end] are the published instants, so "next" never relies on the date alone. */
data class MineDay(val date: LocalDate, val shiftCode: String, val timeLabel: String, val start: Instant? = null, val end: Instant? = null)
data class NextShift(val day: MineDay, val inProgress: Boolean)
/**
 * One shift of a day in the ward view. [names] follow the ward table's order (team, then the admin's order in it);
 * [byTeam] splits them by team when the ward has more than one, so a nurse finds their team at a glance.
 */
data class WardShiftGroup(val timeLabel: String, val names: List<String>, val unfilled: Int, val code: String = "", val seniorUnfilled: Int = 0,
    val byTeam: List<Pair<String, List<String>>> = emptyList())
data class WardDay(val date: LocalDate, val groups: List<WardShiftGroup>)
/** A nurse's stated rest day in the ward view: OF or SOF. */
data class WardRest(val name: String, val kind: String)

sealed interface RosterContent {
    data object Loading : RosterContent
    /** Published roster exists; [days] may be empty when nothing is assigned to the user. */
    /** [rests] are the stated rest days (OF, SOF) by date; a date with neither a shift nor a rest day is unassigned. */
    /** [leaves] are the nurse's approved leave days as roster codes (VY, 반차). */
    data class Mine(val days: List<MineDay>, val rests: Map<LocalDate, String> = emptyMap(), val leaves: Map<LocalDate, String> = emptyMap()) : RosterContent
    /** [rests] lists who has a stated OFF each date; OFF is not a slot, so it never counts toward unfilled slots. */
    /** [leaves] lists who is on approved leave each date (kind VY or 반차), as far as the server lets the viewer see. */
    data class Ward(val days: List<WardDay>, val rests: Map<LocalDate, List<WardRest>> = emptyMap(), val leaves: Map<LocalDate, List<WardRest>> = emptyMap()) : RosterContent
    /** PUBLISHED_ROSTER_NOT_FOUND: nothing confirmed for the month yet. */
    data object NotPublished : RosterContent
    data object NurseIdentityRequired : RosterContent
    data object Forbidden : RosterContent
    data class Retryable(val message: String) : RosterContent
    data class Failed(val message: String) : RosterContent
}

/** One of the nurse's own preferred days off and where it stands; withdrawn ones are left out. */
data class MyOff(val date: LocalDate, val status: String)

sealed interface MyOffState {
    /** Not shown: admins review requests on the off-request screen. */
    data object Hidden : MyOffState
    data object Loading : MyOffState
    data class Loaded(val month: YearMonth, val items: List<MyOff>) : MyOffState
    data object Failed : MyOffState
}

/** What the nurse reads for each status. */
val myOffLabels = mapOf("SUBMITTED" to "검토 중", "CONFIRMED" to "확정됨", "REJECTED" to "반려됨")

/** Own requests that still mean something to the nurse, by date. */
fun myOffRequests(items: List<OffRequest>): List<MyOff> =
    items.filter { it.status in myOffLabels }.sortedWith(compareBy({ it.date }, { it.requestId })).map { MyOff(LocalDate.parse(it.date), it.status) }

/** "확정 2 · 검토 중 1 · 반려 1", in that order, leaving out statuses with none. */
fun myOffSummary(items: List<MyOff>): String =
    listOf("CONFIRMED" to "확정", "SUBMITTED" to "검토 중", "REJECTED" to "반려")
        .mapNotNull { (status, label) -> items.count { it.status == status }.takeIf { it > 0 }?.let { "$label $it" } }
        .joinToString(" · ")

data class RosterScreenState(val month: YearMonth, val mode: RosterMode, val content: RosterContent, val myOff: MyOffState = MyOffState.Hidden)

class PublishedRosterViewModel(
    private val api: NurseFlowApi,
    private val wardId: String,
    val canViewWard: Boolean,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    initialMonth: YearMonth = YearMonth.now(),
    /** Given only for a nurse member, whose own preferred days off show beside the roster. */
    private val offApi: OffRequestApi? = null,
    revisionApi: RevisionApi? = null,
) : ViewModel(scope) {
    private val scope = scope
    private val mutable = MutableStateFlow(RosterScreenState(initialMonth, RosterMode.MINE, RosterContent.Loading))
    val state: StateFlow<RosterScreenState> = mutable.asStateFlow()
    private var request: Job? = null
    private var ticket = 0
    val revisions = revisionApi?.let { PublishedRevisionModel(it, wardId, scope) {
        request?.cancel(); ++ticket
        offRequest?.cancel(); ++offTicket
        mutable.value = mutable.value.copy(content = RosterContent.Forbidden, myOff = MyOffState.Hidden)
    } }
    private var offRequest: Job? = null
    private var offTicket = 0

    init { load(); loadOff() }

    fun selectMode(mode: RosterMode) {
        if (mode == RosterMode.WARD && !canViewWard) return
        if (mode == mutable.value.mode) return
        mutable.value = mutable.value.copy(mode = mode)
        load()
    }

    fun changeMonth(delta: Long) {
        mutable.value = mutable.value.copy(month = mutable.value.month.plusMonths(delta))
        load(); loadOff()
    }

    fun retry() = load()
    fun retryOff() = loadOff()

    private fun loadOff() {
        val off = offApi ?: return
        offRequest?.cancel()
        val mine = ++offTicket
        val month = mutable.value.month
        mutable.value = mutable.value.copy(myOff = MyOffState.Loading)
        offRequest = scope.launch {
            val result = try {
                val items = apiCall { off.list(wardId, month.toString()) }.items
                // The server answers an admin with the whole ward. More than one nurse means the role changed since
                // this screen was built, so nothing is shown as the nurse's own.
                if (items.map { it.nurseId }.distinct().size > 1) MyOffState.Hidden
                else MyOffState.Loaded(month, myOffRequests(items.filter { it.date.startsWith("$month-") }))
            } catch (e: CancellationException) { throw e } catch (_: Exception) { MyOffState.Failed }
            // A newer month owns the card; a late answer for another month never shows.
            if (mine == offTicket) mutable.value = mutable.value.copy(myOff = result)
        }
    }

    fun leave() {
        ++ticket
        request?.cancel()
        revisions?.clear()
        offRequest?.cancel(); ++offTicket
    }

    private var handledEntry: Int? = null
    /** Set when the nurse leaves for the off-request screen, where they may submit or withdraw requests. */
    private var offStale = false

    /** The nurse is opening the off-request screen; their own status is read again when they come back. */
    fun leavingForOffRequests() { offStale = true }

    /** Called once per user entry into this ward. The first entry is served by init; a re-entry refetches. */
    fun enter(token: Int) {
        if (token == handledEntry) {
            // Recomposition or Activity recreation of the same entry, or coming back from the off-request screen.
            if (offStale) { offStale = false; load(); loadOff() }
            return
        }
        offStale = false
        val first = handledEntry == null
        handledEntry = token
        if (!first) { load(); loadOff() }
    }

    private fun load() {
        request?.cancel()
        revisions?.clear()
        val mine = ++ticket
        val target = mutable.value
        mutable.value = target.copy(content = RosterContent.Loading)
        request = scope.launch {
            val content = try {
                val month = target.month.toString()
                when (target.mode) {
                    RosterMode.MINE -> apiCall { api.publishedMine(wardId, month) }.also {
                        if (revisions != null) require(it.wardId == wardId && it.month == month && it.revision != null)
                        if (mine == ticket) revisions?.load(month, target.mode, it.revision)
                    }.toContent()
                    RosterMode.WARD -> apiCall { api.publishedWard(wardId, month) }.also {
                        if (revisions != null) require(it.wardId == wardId && it.month == month && it.revision != null)
                        if (mine == ticket) revisions?.load(month, target.mode, it.revision)
                    }.toContent()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                e.toContent()
            } catch (_: Exception) {
                RosterContent.Failed("근무표를 표시하지 못했어요.")
            }
            // A newer month/mode request owns the screen; drop this late result.
            if (mine == ticket) mutable.value = mutable.value.copy(content = content)
        }
    }

    private fun ApiException.toContent(): RosterContent = when {
        code == "PUBLISHED_ROSTER_NOT_FOUND" -> RosterContent.NotPublished
        code == "NURSE_IDENTITY_REQUIRED" -> RosterContent.NurseIdentityRequired
        status == 403 || code == "WARD_CALENDAR_VIEW_REQUIRED" -> RosterContent.Forbidden
        status == 0 || status in 500..599 -> RosterContent.Retryable(message)
        else -> RosterContent.Failed(message)
    }
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

private fun timeRange(start: String, end: String, zone: ZoneId): String =
    "${Instant.parse(start).atZone(zone).format(timeFormat)}–${Instant.parse(end).atZone(zone).format(timeFormat)}"

internal fun PublishedPersonalCalendarDto.toContent(): RosterContent {
    val zone = ZoneId.of(timeZone)
    return RosterContent.Mine(assignments.sortedBy { it.startsAt }.map {
        MineDay(LocalDate.parse(it.date), it.shiftType, timeRange(it.startsAt, it.endsAt, zone), Instant.parse(it.startsAt), Instant.parse(it.endsAt))
    }, restDays.associate { LocalDate.parse(it.date) to it.kind }, leaveDays.associate { LocalDate.parse(it.date) to leaveCode(it.kind) })
}

/** Approved absences as the roster shows them: annual leave is VY, a half-day is 반차. */
fun leaveCode(kind: String): String = if (kind == "APPROVED_HALF_DAY") "반차" else "VY"

/** Groups by date, then by shift type; the code comes from the published slot, never guessed from times. */
internal fun PublishedWardCalendarDto.toContent(): RosterContent {
    val zone = ZoneId.of(timeZone)
    val position = members.withIndex().associate { (i, m) -> m.nurseId to i }
    val teamOf = members.associate { it.nurseId to it.teamId }
    val teamNames = members.associate { it.teamId to (if (it.teamId == null) "팀 없음" else it.teamName ?: "팀") }
    val grouped = teamOf.values.toSet().size > 1
    fun order(list: List<AssignmentDto>) = list.sortedWith(compareBy<AssignmentDto> { position[it.nurseId] ?: Int.MAX_VALUE }.thenBy { it.displayName })
    val days = slots.groupBy { LocalDate.parse(it.date) }.toSortedMap().map { (date, daySlots) ->
        val groups = daySlots.groupBy { it.shiftTypeId }.values
            .sortedBy { Instant.parse(it.first().startAt) }
            .map { group ->
                val people = order(group.mapNotNull { it.assignment })
                WardShiftGroup(
                    timeRange(group.first().startAt, group.first().endAt, zone),
                    people.map { it.displayName },
                    group.count { it.assignment == null },
                    group.first().shiftCode,
                    group.count { it.assignment == null && it.seniorRequired },
                    if (grouped) people.groupBy { teamOf[it.nurseId] }.map { (team, list) -> (teamNames[team] ?: "팀 없음") to list.map { it.displayName } } else emptyList(),
                )
            }
        WardDay(date, groups)
    }
    val rests = restDays.groupBy { LocalDate.parse(it.date) }.mapValues { (_, list) -> list.map { WardRest(it.displayName, it.kind) }.sortedBy { it.name } }
    val leaves = leaveDays.groupBy { LocalDate.parse(it.date) }.mapValues { (_, list) -> list.map { WardRest(it.displayName, leaveCode(it.kind)) }.sortedBy { it.name } }
    return RosterContent.Ward(days, rests, leaves)
}

/**
 * The own shift in progress at [now], otherwise the first one that starts after it; null when none is left.
 * A shift that already ended today, or a night shift that ended this morning, is never "next".
 */
fun nextShift(days: List<MineDay>, now: Instant): NextShift? {
    val timed = days.filter { it.start != null && it.end != null }.sortedBy { it.start }
    timed.firstOrNull { !it.start!!.isAfter(now) && now.isBefore(it.end) }?.let { return NextShift(it, true) }
    return timed.firstOrNull { it.start!!.isAfter(now) }?.let { NextShift(it, false) }
}

/**
 * How long until "지금·다음 근무" can change: the next shift start or end after [now], but never more than a minute
 * so a date change or a clock adjustment is picked up too.
 */
fun nextRefreshDelay(days: List<MineDay>, now: Instant): java.time.Duration {
    val cap = java.time.Duration.ofMinutes(1)
    val boundary = days.flatMap { listOfNotNull(it.start, it.end) }.filter { it.isAfter(now) }.minOrNull() ?: return cap
    val wait = java.time.Duration.between(now, boundary)
    return if (wait < cap) wait.plusMillis(1) else cap
}

/** Shift counts in the order the codes first appear in the month, e.g. D 8 · E 6 · N 4. No hours: those are for admins. */
/** A published day still has empty slots: what an admin fixes with a revision. */
val WardDay.short: Boolean get() = groups.any { it.unfilled > 0 }

/** Why [day] falls short, one line per shift with empty slots: "D 2명 부족 · 선임 1명 필요". */
fun shortageLines(day: WardDay): List<String> = day.groups.filter { it.unfilled > 0 }.map { g ->
    "${g.code.ifEmpty { "근무" }} ${g.unfilled}명 부족" + if (g.seniorUnfilled > 0) " · 선임 ${g.seniorUnfilled}명 필요" else ""
}

fun shiftCounts(days: List<MineDay>): List<Pair<String, Int>> =
    days.groupingBy { it.shiftCode }.eachCount().entries.sortedBy { e -> days.indexOfFirst { it.shiftCode == e.key } }.map { it.key to it.value }

/** Marks a nurse-day with neither a shift nor a stated rest day: undecided, shown apart from OFF. */
const val UNASSIGNED_MARK = "–"

/**
 * What the nurse's calendar shows for [date]: the day's shift codes and approved leave (VY, 반차), else the stated rest day (OF, SOF), else
 * [UNASSIGNED_MARK] once the month has anything decided. A day without a shift is never shown as OFF by itself.
 */
fun mineDayCodes(days: List<MineDay>, rests: Map<LocalDate, String>, date: LocalDate, leaves: Map<LocalDate, String> = emptyMap()): List<String> {
    val shifts = days.filter { it.date == date }.map { it.shiftCode }.distinct() + listOfNotNull(leaves[date])
    return shifts.ifEmpty { listOfNotNull(rests[date] ?: UNASSIGNED_MARK.takeIf { days.isNotEmpty() || rests.isNotEmpty() || leaves.isNotEmpty() }) }
}
