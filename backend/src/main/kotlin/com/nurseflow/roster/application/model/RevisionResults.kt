package com.nurseflow.roster.application.model

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A17: one publication of a month. Only published rosters; drafts never appear. */
data class PublishedRevision(val revision: Int, val publishedAt: Instant, val current: Boolean)

data class PublishedRevisionHistory(val wardId: UUID, val month: String, val items: List<PublishedRevision>)

data class ChangeNurse(val nurseId: UUID, val displayName: String?)

/** One nurse on a shift, with the code and times that roster has for it. */
data class ShiftAssignee(
    val nurseId: UUID,
    val displayName: String?,
    val shiftCode: String,
    val startsAt: Instant,
    val endsAt: Instant,
)

/**
 * A shift (date and type) whose nurses or times differ between two rosters: both lists in full, unchanged entries
 * included.
 */
data class ShiftChange(
    val date: LocalDate,
    val shiftTypeId: UUID,
    val shiftCode: String,
    val before: List<ShiftAssignee>,
    val after: List<ShiftAssignee>,
)

/** The active publication against the one right before it (decision 17). Absences and drafts are never shown. */
data class PublishedWardChanges(
    val wardId: UUID,
    val month: String,
    val timeZone: String,
    val revision: Int,
    val previousRevision: Int?,
    val changedDates: List<LocalDate>,
    val changes: List<ShiftChange>,
)

/** One day of the signed-in nurse whose shifts differ between the two publications. */
data class PersonalChange(val date: LocalDate, val before: List<PersonalAssignment>, val after: List<PersonalAssignment>)

data class PublishedPersonalChanges(
    val wardId: UUID,
    val month: String,
    val timeZone: String,
    val revision: Int,
    val previousRevision: Int?,
    val changes: List<PersonalChange>,
)

/** A draft assignment that breaks a hard rule now, e.g. after leave was added or the nurse was deactivated. */
data class AffectedAssignment(
    val slotId: UUID,
    val date: LocalDate,
    val shiftTypeId: UUID,
    val shiftCode: String,
    val nurseId: UUID,
    val displayName: String?,
    val violations: List<RuleDiagnostic>,
)

/** Admin view of a revision draft against the published roster it was copied from. */
data class DraftChanges(
    val rosterId: UUID,
    val revision: Int,
    val baseRevision: Int?,
    val changedDates: List<LocalDate>,
    val affectedNurses: List<ChangeNurse>,
    val changes: List<ShiftChange>,
    val affectedAssignments: List<AffectedAssignment>,
)
