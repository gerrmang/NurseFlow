package com.nurseflow.roster.domain.rule

import com.nurseflow.roster.domain.model.WorkPattern

import com.nurseflow.roster.domain.model.ApprovedAbsence
import com.nurseflow.roster.domain.model.ApprovedAbsenceKind
import com.nurseflow.roster.domain.model.RuleSeverity
import com.nurseflow.roster.domain.model.RuleViolation
import com.nurseflow.roster.domain.model.ShiftAssignment
import com.nurseflow.roster.domain.model.ShiftKind
import java.time.Instant

/**
 * Deterministic hard-rule validation for a single candidate assignment.
 * This is a domain component only; persistence, ward authorization, and API
 * response mapping belong in later application/service layers.
 */
class RosterRuleValidator {
    fun validate(
        candidate: ShiftAssignment,
        existingAssignments: Collection<ShiftAssignment>,
        approvedAbsences: Collection<ApprovedAbsence>,
        workPattern: WorkPattern = WorkPattern.GENERAL,
        consecutiveWork: ConsecutiveWorkRule? = null,
        confirmedOffs: ConfirmedOffRequestRule? = null,
    ): List<RuleViolation> {
        if (!candidate.startsAt.isBefore(candidate.endsAt)) {
            return listOf(
                RuleViolation(
                    code = "INVALID_SHIFT_INTERVAL",
                    severity = RuleSeverity.HARD,
                    message = "근무 종료 시각은 시작 시각보다 뒤여야 합니다.",
                    affectedDate = candidate.shiftDate,
                ),
            )
        }

        val violations = mutableListOf<RuleViolation>()
        consecutiveWork?.validate(candidate, existingAssignments)?.let(violations::add)
        confirmedOffs?.validate(candidate)?.let(violations::add)
        if (!workPattern.allows(candidate.kind)) {
            violations += RuleViolation("SHIFT_KIND_NOT_ALLOWED", RuleSeverity.HARD,
                "간호사의 근무 형태에서 허용하지 않는 근무입니다.", candidate.shiftDate)
        }

        approvedAbsences
            .asSequence()
            .filter { it.nurseId == candidate.nurseId }
            .filter { overlaps(candidate.startsAt, candidate.endsAt, it.startsAt, it.endsAt) }
            .forEach { absence ->
                val code = when (absence.kind) {
                    ApprovedAbsenceKind.APPROVED_LEAVE -> "APPROVED_LEAVE_OVERLAP"
                    ApprovedAbsenceKind.APPROVED_HALF_DAY -> "APPROVED_HALF_DAY_OVERLAP"
                }
                val message = when (absence.kind) {
                    ApprovedAbsenceKind.APPROVED_LEAVE -> "이미 등록된 승인 휴가 시간과 겹칩니다."
                    ApprovedAbsenceKind.APPROVED_HALF_DAY -> "이미 등록된 반차 시간과 겹칩니다."
                }
                violations += RuleViolation(
                    code = code,
                    severity = RuleSeverity.HARD,
                    message = message,
                    affectedDate = candidate.shiftDate,
                )
            }

        existingAssignments
            .asSequence()
            .filter { it.nurseId == candidate.nurseId }
            .filterNot { candidate.assignmentId != null && it.assignmentId == candidate.assignmentId }
            .filter { overlaps(candidate.startsAt, candidate.endsAt, it.startsAt, it.endsAt) }
            .forEach {
                violations += RuleViolation(
                    code = "SHIFT_TIME_OVERLAP",
                    severity = RuleSeverity.HARD,
                    message = "같은 시간대에 다른 근무가 이미 배정되어 있습니다.",
                    affectedDate = candidate.shiftDate,
                )
            }

        // One shift per nurse per date: back-to-back D·E·N do not overlap in time, but they make a 24-hour shift.
        val sameDayShift = existingAssignments.any {
            it.nurseId == candidate.nurseId && it.shiftDate == candidate.shiftDate &&
                !(candidate.assignmentId != null && it.assignmentId == candidate.assignmentId)
        }
        if (sameDayShift) {
            violations += RuleViolation(
                code = "SAME_DAY_SHIFT",
                severity = RuleSeverity.HARD,
                message = "같은 날짜에 이미 다른 근무가 배정되어 있습니다. 하루에 한 근무만 배치할 수 있습니다.",
                affectedDate = candidate.shiftDate,
            )
        }

        val nightToDayConflict = existingAssignments.any { existing ->
            existing.nurseId == candidate.nurseId &&
                when (candidate.kind) {
                    ShiftKind.DAY ->
                        existing.kind == ShiftKind.NIGHT &&
                            existing.shiftDate.plusDays(1) == candidate.shiftDate

                    ShiftKind.NIGHT ->
                        existing.kind == ShiftKind.DAY &&
                            candidate.shiftDate.plusDays(1) == existing.shiftDate

                    ShiftKind.EVENING, ShiftKind.OTHER -> false
                }
        }

        if (nightToDayConflict) {
            violations += RuleViolation(
                code = "REST_AFTER_NIGHT",
                severity = RuleSeverity.HARD,
                message = "나이트 근무 다음 날에는 데이 근무를 배치할 수 없습니다.",
                affectedDate = candidate.shiftDate,
            )
        }

        val eveningToDayConflict = existingAssignments.any { existing ->
            existing.nurseId == candidate.nurseId &&
                ((candidate.kind == ShiftKind.DAY && existing.kind == ShiftKind.EVENING &&
                    existing.shiftDate.plusDays(1) == candidate.shiftDate) ||
                    (candidate.kind == ShiftKind.EVENING && existing.kind == ShiftKind.DAY &&
                        candidate.shiftDate.plusDays(1) == existing.shiftDate))
        }

        if (eveningToDayConflict) {
            violations += RuleViolation(
                code = "REST_AFTER_EVENING",
                severity = RuleSeverity.HARD,
                message = "이브닝 근무 다음 날에는 데이 근무를 배치할 수 없습니다.",
                affectedDate = candidate.shiftDate,
            )
        }

        return violations.distinctBy { it.code to it.affectedDate }
    }

    /** Uses half-open intervals [start, end), so adjacent shifts do not overlap. */
    private fun overlaps(
        firstStart: Instant,
        firstEnd: Instant,
        secondStart: Instant,
        secondEnd: Instant,
    ): Boolean = firstStart < secondEnd && secondStart < firstEnd
}
