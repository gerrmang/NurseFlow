package com.nurseflow.policy.application.service

import com.nurseflow.common.audit.AuditLog
import com.nurseflow.policy.application.model.ShiftTypeRow
import com.nurseflow.policy.persistence.repository.ShiftTypeJdbcRepository
import com.nurseflow.roster.domain.model.ShiftKind
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalTime
import java.util.UUID

/**
 * The ward's basic D/E/N shift types, created by the server so no admin has to enter them one by one.
 * A new ward gets all three when it is created; an existing ward gets only the kinds it has never had
 * ([DefaultShiftTypeBackfill]). Admins can change or deactivate every value afterwards.
 *
 * Hours follow the common ward schedule (D 07–15, E 15–23, N 23–07). No break is assumed, so the recognized
 * and monthly credit minutes are the worked time minus the break, as the shift type screen computes them.
 */
@Component
class DefaultShiftTypes(private val repo: ShiftTypeJdbcRepository, private val audit: AuditLog) {
    /**
     * Creates the defaults whose kind the ward has no shift type of, active or not: a kind the admin switched off
     * stays off, and an existing type is never changed. A default code already used by another kind gets the
     * first free code with the same letter (D1, D2…). Caller holds the ward lock or created the ward in the same
     * transaction. Bumps the policy revision once when anything was created, so an open settings screen gets 412.
     */
    fun createMissing(wardId: UUID, actor: String): List<ShiftTypeRow> {
        val existing = repo.list(wardId, includeInactive = true)
        val taken = existing.mapTo(mutableSetOf()) { it.code }
        val created = DEFAULTS.filter { default -> existing.none { it.kind == default.kind } }.map { default ->
            val code = freeCode(default.code, taken).also(taken::add)
            default.toRow(wardId, code).also(repo::insert)
        }
        if (created.isNotEmpty()) {
            repo.bumpPolicyRevision(wardId, actor, Instant.now())
            created.forEach { audit.record(wardId, actor, "SHIFT_TYPE_CREATED", it.id.toString()) }
        }
        return created
    }

    data class Default(
        val code: String,
        val displayName: String,
        val kind: ShiftKind,
        val start: LocalTime,
        val end: LocalTime,
        val breakMinutes: Int = 0,
    ) {
        val spansMidnight: Boolean get() = !end.isAfter(start)
        val creditMinutes: Int get() = ShiftTypeService.durationMinutes(start, end, spansMidnight) - breakMinutes

        fun toRow(wardId: UUID, code: String) = ShiftTypeRow(
            id = UUID.randomUUID(), wardId = wardId, code = code, displayName = displayName, kind = kind,
            start = start, end = end, spansMidnight = spansMidnight, active = true, breakMinutes = breakMinutes,
            recognizedMinutes = creditMinutes, targetCreditMinutes = creditMinutes,
        )
    }

    companion object {
        /** System actor recorded for defaults added to existing wards at startup. */
        const val SYSTEM_ACTOR = "system:default-shift-types"

        val DEFAULTS = listOf(
            Default("D", "데이", ShiftKind.DAY, LocalTime.of(7, 0), LocalTime.of(15, 0)),
            Default("E", "이브닝", ShiftKind.EVENING, LocalTime.of(15, 0), LocalTime.of(23, 0)),
            Default("N", "나이트", ShiftKind.NIGHT, LocalTime.of(23, 0), LocalTime.of(7, 0)),
        )

        private fun freeCode(base: String, taken: Set<String>): String =
            if (base !in taken) base else generateSequence(1) { it + 1 }.map { "$base$it" }.first { it !in taken }
    }
}
