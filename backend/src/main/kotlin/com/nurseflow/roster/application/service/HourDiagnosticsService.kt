package com.nurseflow.roster.application.service

import com.nurseflow.common.error.BusinessException
import com.nurseflow.common.error.ErrorCode
import com.nurseflow.policy.application.service.TargetHourPolicyService
import com.nurseflow.policy.domain.HourAbsence
import com.nurseflow.policy.domain.HourNurse
import com.nurseflow.policy.domain.HourRestDay
import com.nurseflow.policy.domain.HourShift
import com.nurseflow.policy.domain.MonthTarget
import com.nurseflow.policy.domain.NurseHours
import com.nurseflow.policy.domain.TargetHourCalculator
import com.nurseflow.policy.domain.TargetHourPolicy
import com.nurseflow.policy.persistence.repository.ShiftTypeJdbcRepository
import com.nurseflow.policy.persistence.repository.TargetHourJdbcRepository
import com.nurseflow.roster.domain.model.ApprovedAbsenceKind
import com.nurseflow.roster.persistence.entity.DbRoster
import com.nurseflow.roster.persistence.repository.RosterJdbcRepository
import com.nurseflow.ward.application.service.WardService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.YearMonth
import java.util.UUID

data class HourDiagnostics(
    val rosterId: UUID,
    val month: YearMonth,
    val status: String,
    val revision: Int,
    val policyRevision: Int,
    val policy: TargetHourPolicy,
    val target: MonthTarget,
    /** False when the previous month has no published roster, so its month-end Night cannot carry in. */
    val previousMonthPublished: Boolean,
    val nurses: List<NurseHours>,
)

/**
 * Per-nurse actual, credited, target and remaining minutes of one roster (A13). Admin only: it shows every
 * nurse's hours, and drafts are never shown to nurses. Computed on read from the roster and the ward's current
 * policy, so it never goes stale and changes nothing.
 */
@Service
class HourDiagnosticsService(
    private val rosters: RosterJdbcRepository,
    private val hours: TargetHourJdbcRepository,
    private val policies: TargetHourPolicyService,
    private val revisions: ShiftTypeJdbcRepository,
    private val wards: WardService,
) {
    @Transactional(readOnly = true)
    fun diagnose(rosterId: UUID, actor: String): HourDiagnostics {
        val roster = rosters.findRoster(rosterId) ?: throw BusinessException(ErrorCode.ROSTER_NOT_FOUND)
        wards.requireAdmin(roster.wardId, actor)
        val month = YearMonth.parse(roster.month)
        val policyRevision = revisions.policyRevision(roster.wardId)
        val policy = policies.policyOf(roster.wardId)
        val target = policies.monthTarget(roster.wardId, month, policy)
        val (previousPublished, nurses) = compute(roster, month, policy, target, hours.assignedShifts(rosterId), hours.restDays(rosterId))
        return HourDiagnostics(roster.id, month, roster.status, roster.revision, policyRevision, policy, target, previousPublished, nurses)
    }

    /**
     * What automatic placement starts from (A19b): each rosterable nurse's target and the minutes already credited
     * by leave, half-days, admin-entered SOF and a carried-in Night, plus every slot's shift minutes. Shifts of this
     * roster are left out: the engine adds the kept ones itself. So are the [dropped] SOF days (suggested ones this
     * run replaces). [target] is the calendar the run checked its input with ([monthTarget]): public holidays are
     * imported without the ward lock, so reading them again could give placement another calendar. The caller holds
     * the roster lock and has checked access.
     */
    fun generationBaseline(
        roster: DbRoster, target: MonthTarget, dropped: Set<Pair<UUID, java.time.LocalDate>> = emptySet(),
    ): GenerationHours {
        val month = YearMonth.parse(roster.month)
        val policy = policies.policyOf(roster.wardId)
        val slots = hours.slotShifts(roster.id)
        val (_, nurses) = compute(roster, month, policy, target, emptyList(), hours.restDays(roster.id).filter { (it.nurseId to it.date) !in dropped })
        val rosterable = rosters.activeNurses(roster.wardId).map { it.id }.toSet()
        return GenerationHours(policy, target, slots, nurses.filter { it.nurse.nurseId in rosterable }.associateBy { it.nurse.nurseId })
    }

    /** The month's target calendar under the ward's current policy. */
    fun monthTarget(roster: DbRoster): MonthTarget = YearMonth.parse(roster.month).let { policies.monthTarget(roster.wardId, it, policies.policyOf(roster.wardId)) }

    private fun compute(
        roster: DbRoster, month: YearMonth, policy: TargetHourPolicy, target: MonthTarget,
        ownShifts: List<HourShift>, restDays: List<HourRestDay>,
    ): Pair<Boolean, List<NurseHours>> {
        // Decision 14: the previous month's last-day Night ends in this month and counts here. Only a published
        // previous month is authoritative; its draft may still change.
        val previous = rosters.activePublished(roster.wardId, month.minusMonths(1).toString())
        val carried = previous?.let { prev -> hours.assignedShifts(prev.id).filter { TargetHourCalculator.attributedMonth(it, roster.zone) == month } }
            .orEmpty()
        val shifts = ownShifts + carried
        // Leave stored on any other active published roster can run into this month, however long it is: select by
        // overlap with the month, like the placement rules (adjacentPublishedAbsences). The calculator clips it.
        val monthStart = month.atDay(1).atStartOfDay(roster.zone).toInstant()
        val monthEnd = month.plusMonths(1).atDay(1).atStartOfDay(roster.zone).toInstant()
        val otherPublished = rosters.adjacentPublishedAbsences(roster.wardId, roster.month)
            .filter { it.startsAt < monthEnd && it.endsAt > monthStart }
            .map { HourAbsence(it.nurseId, ApprovedAbsenceKind.valueOf(it.kind), it.startsAt, it.endsAt) }
        val absences = hours.absences(roster.id) + otherPublished
        val rosterable = rosters.activeNurses(roster.wardId).map { it.id }.toSet()
        val involved = rosterable + shifts.map { it.nurseId } + absences.map { it.nurseId } + restDays.map { it.nurseId }
        // Inactive or non-rosterable records appear only when this roster still holds time for them.
        val inWard = hours.wardNurses(roster.wardId).filter { it.nurseId in involved }
        val movedAway = (involved - inWard.map { it.nurseId }.toSet()).mapNotNull(hours::nurse)
        val nurses = (inWard + movedAway)
            .map { HourNurse(it.nurseId, it.displayName, it.workPattern, it.nurseId in rosterable) }
        return (previous != null) to TargetHourCalculator.diagnose(month, roster.zone, target, policy, nurses, shifts, absences, restDays)
    }
}

data class GenerationHours(
    val policy: TargetHourPolicy,
    val target: MonthTarget,
    /** Every slot of the roster by id, with a placeholder nurse. */
    val slots: Map<UUID, HourShift>,
    /** Rosterable nurses' starting hours. */
    val nurses: Map<UUID, NurseHours>,
)
