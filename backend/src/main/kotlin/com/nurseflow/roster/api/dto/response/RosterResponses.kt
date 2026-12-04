package com.nurseflow.roster.api.dto.response

import com.nurseflow.roster.domain.model.RuleViolation
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class StaffingSummary(val required: Int, val assigned: Int, val unfilled: Int, val hardRuleViolations: Int = 0, val seniorUnfilled: Int = 0)

data class AssignmentView(val nurseId: UUID, val displayName: String, val locked: Boolean)

data class SlotView(
    val slotId: UUID,
    val date: LocalDate,
    val shiftTypeId: UUID,
    /** Code and kind stored with the slot: a published slot keeps them even after the type is edited. */
    val shiftCode: String,
    val shiftKind: String,
    val startAt: Instant,
    val endAt: Instant,
    val status: String,
    val assignment: AssignmentView?,
    val teamId: UUID? = null,
    val seniorRequired: Boolean = false,
)

data class RosterSummary(
    val rosterId: UUID,
    val wardId: UUID,
    val month: String,
    val status: String,
    val revision: Int,
    val timeZone: String,
    val staffing: StaffingSummary,
    val publishedAt: Instant? = null,
    val needsRevalidation: Boolean = false,
)

data class RosterView(
    val rosterId: UUID,
    val wardId: UUID,
    val month: String,
    val status: String,
    val revision: Int,
    val timeZone: String,
    val staffing: StaffingSummary,
    val slots: List<SlotView>,
    val publishedAt: Instant? = null,
    val needsRevalidation: Boolean = false,
)

data class ApprovedAbsenceView(
    val absenceId: UUID,
    val nurseId: UUID,
    val kind: String,
    val startsAt: Instant,
    val endsAt: Instant,
)

data class AbsenceMutation(val absence: ApprovedAbsenceView, val rosterRevision: Int)

data class RuleDiagnostic(
    val code: String,
    val severity: String,
    val message: String,
    val affectedDate: LocalDate? = null,
) {
    companion object {
        fun from(violation: RuleViolation) = RuleDiagnostic(
            violation.code, violation.severity.name, violation.message, violation.affectedDate,
        )
    }
}

data class AssignmentValidation(
    val allowed: Boolean,
    val hardViolations: List<RuleDiagnostic>,
    val softWarnings: List<RuleDiagnostic> = emptyList(),
    val rosterRevision: Int,
)

data class GenerationJob(
    val jobId: UUID,
    val rosterId: UUID,
    val status: String,
    val sourceRosterRevision: Int,
    val createdAt: Instant,
    val progressPercent: Int? = null,
    val resultRosterRevision: Int? = null,
    val staffing: StaffingSummary? = null,
    val diagnostics: List<RuleDiagnostic> = emptyList(),
    val finishedAt: Instant? = null,
    /** A19a: ward policy revision when the job was accepted; null for older jobs. */
    val sourcePolicyRevision: Int? = null,
    /** A19a: engine that placed the result; null for older jobs and jobs that ended before placing. */
    val engine: String? = null,
    /** A19a: why each slot left empty stayed empty. */
    val unfilledSlots: List<GenerationUnfilledSlot> = emptyList(),
)

data class GenerationUnfilledSlot(
    val slotId: UUID,
    val date: LocalDate,
    val shiftTypeId: UUID,
    val shiftCode: String,
    val teamId: UUID?,
    val seniorRequired: Boolean,
    val candidateCount: Int,
    val reason: String,
    val message: String,
    val blockers: List<GenerationBlocker>,
)

data class GenerationBlocker(val code: String, val nurseCount: Int)

data class PublishedWardCalendar(
    val wardId: UUID,
    val month: String,
    val revision: Int,
    val timeZone: String,
    val staffing: StaffingSummary,
    val slots: List<SlotView>,
    /** Rest days (OF, SOF) the roster states explicitly; a date with neither a shift nor one of these is unassigned. */
    val restDays: List<PublishedRestDay> = emptyList(),
    /**
     * The nurses of the ward table in display order: by team (team order, no team last), then the admin's seniority
     * order inside the team, then name. Everyone with a shift or rest day this month, plus every nurse rostering places.
     */
    val members: List<PublishedMember> = emptyList(),
    /** Approved leave (VY) and half-days by date: every nurse's for a ward admin, only the viewer's own for a nurse. No reason. */
    val leaveDays: List<PublishedLeaveDay> = emptyList(),
)

/** A row of the published ward table; [teamId] and [teamName] are null for a nurse without a team. */
data class PublishedMember(val nurseId: UUID, val displayName: String, val teamId: UUID?, val teamName: String?)


/** A date an approved absence covers in the ward's time zone; kind is APPROVED_LEAVE (VY) or APPROVED_HALF_DAY. */
data class PublishedLeaveDay(val nurseId: UUID, val displayName: String, val date: LocalDate, val kind: String)

/** An explicit rest day of a published roster: OF (off) or SOF (Night compensation off). */
data class PublishedRestDay(val nurseId: UUID, val displayName: String, val date: LocalDate, val kind: String)

/** The nurse's own explicit rest day of a published roster. */
data class PersonalRestDay(val date: LocalDate, val kind: String)

data class PersonalAssignment(
    val date: LocalDate,
    val shiftType: String,
    val startsAt: Instant,
    val endsAt: Instant,
)

data class PublishedPersonalCalendar(
    val wardId: UUID,
    val month: String,
    val revision: Int,
    val timeZone: String,
    val assignments: List<PersonalAssignment>,
    val restDays: List<PersonalRestDay> = emptyList(),
    /** The nurse's own approved leave (VY) and half-days by date; no reason. */
    val leaveDays: List<PersonalLeaveDay> = emptyList(),
)

/** A date the nurse's own approved absence covers: APPROVED_LEAVE (VY) or APPROVED_HALF_DAY. */
data class PersonalLeaveDay(val date: LocalDate, val kind: String)

data class Items<T>(val items: List<T>)
