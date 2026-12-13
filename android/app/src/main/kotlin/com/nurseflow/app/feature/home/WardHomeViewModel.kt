package com.nurseflow.app.feature.home

import androidx.lifecycle.ViewModel
import com.nurseflow.app.core.network.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** One card's value; a failed card never hides the others. */
sealed interface Part<out T> {
    data class Ok<T>(val value: T) : Part<T>
    data class Failed(val code: String?, val message: String) : Part<Nothing>
}

/** Where a month's roster stands for the admin home card. */
enum class MonthStage { NOT_STARTED, DRAFT, PUBLISHED, REVISING }

data class MonthStatus(
    val month: YearMonth, val stage: MonthStage, val unfilled: Int = 0, val violations: Int = 0,
    val offDeadline: Instant? = null, val offSubmitters: Int? = null,
)

data class AdminHome(
    val months: List<Part<MonthStatus>>,
    val pendingInvitations: Part<Int>,
    val unassignedTeam: Part<Int>,
    val careerToConfirm: Part<Int>,
    val staffCount: Int?,
    /** Shift code → people on today's published roster, in D/E/N order; null when not viewable. */
    val today: Part<List<Pair<String, Int>>>?,
)

data class Shift(val date: LocalDate, val code: String, val startsAt: Instant, val endsAt: Instant)
data class NurseHome(val next: Shift?, val week: List<Pair<LocalDate, String?>>, val published: Boolean)

sealed interface WardHomeState {
    data object Loading : WardHomeState
    data class Ready(val admin: AdminHome?, val nurse: Part<NurseHome>?) : WardHomeState
}

/** Wraps the API clients the home reads, so the view model is testable with fakes. */
interface WardHomeSource {
    suspend fun rosters(month: YearMonth): List<RosterSummaryDto>
    suspend fun offRequests(month: YearMonth): OffRequestList
    suspend fun invitations(): List<InvitationDto>
    suspend fun staff(): List<AdminStaff>
    suspend fun wardCalendar(month: YearMonth): PublishedWardCalendarDto
    suspend fun mine(month: YearMonth): PublishedPersonalCalendarDto
}

/**
 * Ward home (Figma J4 nurse / J5 admin, web WardHomePage): the first screen after choosing a ward.
 * Admin cards combine existing APIs; nurse cards read only the nurse's own published assignments.
 * Work hours are never shown to nurses (design decision 4).
 */
class WardHomeViewModel(
    private val source: WardHomeSource,
    private val admin: Boolean,
    private val canViewWard: Boolean,
    private val zone: ZoneId = ZoneId.of("Asia/Seoul"),
    private val clock: () -> Instant = Instant::now,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val scope = scope
    private val mutable = MutableStateFlow<WardHomeState>(WardHomeState.Loading)
    val state = mutable.asStateFlow()
    private var job: Job? = null
    val today: LocalDate get() = clock().atZone(zone).toLocalDate()

    init { reload() }

    fun reload() {
        job?.cancel()
        if (mutable.value !is WardHomeState.Ready) mutable.value = WardHomeState.Loading
        job = scope.launch {
            val today = today
            val thisMonth = YearMonth.from(today)
            coroutineScope {
                val adminPart = if (admin) async { loadAdmin(thisMonth, today) } else null
                val nursePart = async { loadNurse(thisMonth, today) }
                val nurse = nursePart.await()
                // An admin without a nurse record has no personal schedule: show only the admin cards then.
                val showNurse = !admin || !(nurse is Part.Failed && nurse.code == "NURSE_IDENTITY_REQUIRED")
                mutable.value = WardHomeState.Ready(adminPart?.await(), if (showNurse) nurse else null)
            }
        }
    }

    private suspend fun <T> part(block: suspend () -> T): Part<T> = try {
        Part.Ok(apiCall { block() })
    } catch (e: CancellationException) { throw e } catch (e: ApiException) {
        Part.Failed(e.code, e.message)
    } catch (e: Exception) {
        Part.Failed(null, "불러오지 못했어요.")
    }

    private suspend fun loadAdmin(thisMonth: YearMonth, today: LocalDate): AdminHome = coroutineScope {
        val staff = async { part { source.staff() } }
        val invitations = async { part { source.invitations() } }
        val todayPart = if (canViewWard) async { part { todayCounts(source.wardCalendar(thisMonth), today) } } else null
        val staffValue = (staff.await() as? Part.Ok)?.value
        val months = listOf(thisMonth, thisMonth.plusMonths(1)).map { month -> async { monthStatus(month, staffValue?.count { it.active }) } }.map { it.await() }
        AdminHome(
            months = months,
            pendingInvitations = invitations.await().map { list -> list.count { it.status == "PENDING" } },
            unassignedTeam = staff.await().map { list -> list.count { it.active && it.team == null } },
            careerToConfirm = staff.await().map { list -> list.count { it.active && it.profile.status == "PENDING" } },
            staffCount = staffValue?.count { it.active },
            today = todayPart?.await(),
        )
    }

    private suspend fun monthStatus(month: YearMonth, staffCount: Int?): Part<MonthStatus> = part {
        val rosters = source.rosters(month)
        val draft = rosters.firstOrNull { it.status == "DRAFT" }
        val published = rosters.any { it.status == "PUBLISHED" }
        when {
            draft != null && published -> MonthStatus(month, MonthStage.REVISING, draft.staffing.unfilled, draft.staffing.hardRuleViolations)
            draft != null -> MonthStatus(month, MonthStage.DRAFT, draft.staffing.unfilled, draft.staffing.hardRuleViolations)
            published -> MonthStatus(month, MonthStage.PUBLISHED)
            else -> {
                val off = runCatching { source.offRequests(month) }.getOrNull()
                MonthStatus(month, MonthStage.NOT_STARTED, offDeadline = off?.deadline?.let(Instant::parse),
                    offSubmitters = off?.items?.filter { it.holdsDate }?.map { it.nurseId }?.distinct()?.size)
            }
        }
    }

    private fun todayCounts(calendar: PublishedWardCalendarDto, today: LocalDate): List<Pair<String, Int>> {
        val counts = calendar.slots.filter { it.date == today.toString() && it.assignment != null }
            .groupingBy { it.shiftCode.ifBlank { "?" } }.eachCount()
        val order = listOf("D", "E", "N")
        return counts.entries.sortedBy { order.indexOf(it.key).let { i -> if (i < 0) 99 else i } }.map { it.key to it.value }
    }

    private suspend fun loadNurse(thisMonth: YearMonth, today: LocalDate): Part<NurseHome> {
        val current = part { source.mine(thisMonth) }
        if (current is Part.Failed && current.code != "PUBLISHED_ROSTER_NOT_FOUND") return current
        val next = part { source.mine(thisMonth.plusMonths(1)) }
        val shifts = listOfNotNull((current as? Part.Ok)?.value, (next as? Part.Ok)?.value).flatMap { it.assignments }.mapNotNull { a ->
            runCatching { Shift(LocalDate.parse(a.date), a.shiftType, Instant.parse(a.startsAt), Instant.parse(a.endsAt)) }.getOrNull()
        }.sortedBy { it.startsAt }
        val now = clock()
        val monday = today.with(DayOfWeek.MONDAY)
        val week = (0L..6L).map { offset -> monday.plusDays(offset).let { day -> day to shifts.firstOrNull { it.date == day }?.code } }
        return Part.Ok(NurseHome(shifts.firstOrNull { it.endsAt > now }, week, published = current is Part.Ok))
    }
}

private fun <T, R> Part<T>.map(transform: (T) -> R): Part<R> = when (this) {
    is Part.Ok -> Part.Ok(transform(value))
    is Part.Failed -> this
}

/** Real API clients behind [WardHomeSource]. Admin-only reads are only called for an admin. */
class ApiWardHomeSource(
    private val wardId: String,
    private val api: NurseFlowApi,
    private val draft: DraftRosterApi,
    private val off: OffRequestApi,
    private val invites: InvitationApi,
    private val staffApi: StaffAdminApi,
) : WardHomeSource {
    override suspend fun rosters(month: YearMonth) = draft.rosters(wardId, month.toString()).items
    override suspend fun offRequests(month: YearMonth) = off.list(wardId, month.toString())
    override suspend fun invitations() = invites.list(wardId).items
    override suspend fun staff() = staffApi.staff(wardId).items
    override suspend fun wardCalendar(month: YearMonth) = api.publishedWard(wardId, month.toString())
    override suspend fun mine(month: YearMonth) = api.publishedMine(wardId, month.toString())
}
