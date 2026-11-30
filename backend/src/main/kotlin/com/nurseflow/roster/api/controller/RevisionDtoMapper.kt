package com.nurseflow.roster.api.controller

import com.nurseflow.roster.api.dto.response.*
import com.nurseflow.roster.application.model.PublishedRevisionHistory as History
import com.nurseflow.roster.application.model.ChangeNurse as Nurse
import com.nurseflow.roster.application.model.ShiftChange as Change
import com.nurseflow.roster.application.model.PublishedWardChanges as WardChanges
import com.nurseflow.roster.application.model.PublishedPersonalChanges as PersonalChanges
import com.nurseflow.roster.application.model.DraftChanges as Draft

internal fun History.toResponse() = PublishedRevisionHistory(wardId, month, items.map { PublishedRevision(it.revision, it.publishedAt, it.current) })
internal fun Nurse.toResponse() = ChangeNurse(nurseId, displayName)
internal fun com.nurseflow.roster.application.model.ShiftAssignee.toResponse() = ShiftAssignee(nurseId, displayName, shiftCode, startsAt, endsAt)
internal fun Change.toResponse() = ShiftChange(date, shiftTypeId, shiftCode, before.map { it.toResponse() }, after.map { it.toResponse() })
internal fun WardChanges.toResponse() =
    PublishedWardChanges(wardId, month, timeZone, revision, previousRevision, changedDates, changes.map { it.toResponse() })
internal fun PersonalChanges.toResponse() = PublishedPersonalChanges(
    wardId, month, timeZone, revision, previousRevision,
    changes.map { PersonalChange(it.date, it.before.map { a -> a.toResponse() }, it.after.map { a -> a.toResponse() }) },
)
internal fun Draft.toResponse() = DraftChanges(
    rosterId, revision, baseRevision, changedDates, affectedNurses.map { it.toResponse() }, changes.map { it.toResponse() },
    affectedAssignments.map {
        AffectedAssignment(it.slotId, it.date, it.shiftTypeId, it.shiftCode, it.nurseId, it.displayName, it.violations.map { v -> v.toResponse() })
    },
)
