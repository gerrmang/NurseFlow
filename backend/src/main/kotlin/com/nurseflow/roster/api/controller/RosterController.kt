package com.nurseflow.roster.api.controller

import com.nurseflow.common.security.CurrentSubject
import com.nurseflow.roster.api.dto.request.*
import com.nurseflow.roster.api.dto.response.*
import com.nurseflow.roster.application.generation.GenerationCoordinator
import com.nurseflow.roster.application.service.RosterService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1")
class RosterController(private val service: RosterService, private val generation: GenerationCoordinator) {
    @GetMapping("/wards/{wardId}/rosters")
    fun list(@PathVariable wardId: UUID, @RequestParam month: String, @CurrentSubject subject: String): Items<RosterSummary> =
        Items(service.listRosters(wardId, month, subject).map { it.toResponse() })

    @PostMapping("/wards/{wardId}/rosters")
    fun create(
        @PathVariable wardId: UUID,
        @Valid @RequestBody request: CreateRosterRequest,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @CurrentSubject subject: String,
    ): ResponseEntity<RosterView> {
        val result = service.createRoster(wardId, request.toCommand(), subject, idempotencyKey)
        return ResponseEntity.status(HttpStatus.CREATED).eTag(service.etag(result.rosterId, result.revision)).body(result.toResponse())
    }

    @GetMapping("/rosters/{rosterId}")
    fun get(@PathVariable rosterId: UUID, @CurrentSubject subject: String): ResponseEntity<RosterView> {
        val result = service.getRoster(rosterId, subject)
        return ResponseEntity.ok().eTag(service.etag(result.rosterId, result.revision)).body(result.toResponse())
    }

    /** Discards a draft; a published roster of the month stays in force untouched. */
    @DeleteMapping("/rosters/{rosterId}")
    fun discard(
        @PathVariable rosterId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @CurrentSubject subject: String,
    ): ResponseEntity<Void> {
        service.discardDraft(rosterId, ifMatch, subject)
        return ResponseEntity.noContent().build()
    }

    @PutMapping("/rosters/{rosterId}/requirements")
    fun requirements(
        @PathVariable rosterId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @Valid @RequestBody request: ReplaceRequirementsRequest,
        @CurrentSubject subject: String,
    ): ResponseEntity<RosterSummary> {
        val result = service.replaceRequirements(rosterId, ifMatch, request.toCommand(), subject)
        return ResponseEntity.ok().eTag(service.etag(result.rosterId, result.revision)).body(result.toResponse())
    }

    @PutMapping("/rosters/{rosterId}/requirements/adjustments")
    fun adjustRequirements(@PathVariable rosterId: UUID, @RequestHeader("If-Match") ifMatch: String,
        @Valid @RequestBody request: AdjustRequirementsRequest, @CurrentSubject subject: String): ResponseEntity<RosterSummary> {
        val result = service.replaceRequirements(rosterId, ifMatch, ReplaceRequirementsRequest(request.items).toCommand(), subject, true, request.releaseSlotIds)
        return ResponseEntity.ok().eTag(service.etag(result.rosterId,result.revision)).body(result.toResponse())
    }

    @GetMapping("/rosters/{rosterId}/absences")
    fun absences(@PathVariable rosterId: UUID, @CurrentSubject subject: String): Items<ApprovedAbsenceView> =
        Items(service.listAbsences(rosterId, subject).map { it.toResponse() })

    @PostMapping("/rosters/{rosterId}/absences")
    fun addAbsence(
        @PathVariable rosterId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: ApprovedAbsenceInput,
        @CurrentSubject subject: String,
    ): ResponseEntity<ApprovedAbsenceView> {
        val result = service.addAbsence(rosterId, ifMatch, idempotencyKey, request.toCommand(), subject)
        return ResponseEntity.status(HttpStatus.CREATED).eTag(service.etag(rosterId, result.rosterRevision)).body(result.absence.toResponse())
    }

    @PutMapping("/rosters/{rosterId}/absences/{absenceId}")
    fun updateAbsence(
        @PathVariable rosterId: UUID,
        @PathVariable absenceId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @Valid @RequestBody request: ApprovedAbsenceInput,
        @CurrentSubject subject: String,
    ): ResponseEntity<ApprovedAbsenceView> {
        val result = service.updateAbsence(rosterId, absenceId, ifMatch, request.toCommand(), subject)
        return ResponseEntity.ok().eTag(service.etag(rosterId, result.rosterRevision)).body(result.absence.toResponse())
    }

    @DeleteMapping("/rosters/{rosterId}/absences/{absenceId}")
    fun deleteAbsence(
        @PathVariable rosterId: UUID,
        @PathVariable absenceId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @CurrentSubject subject: String,
    ): ResponseEntity<Void> {
        val revision = service.deleteAbsence(rosterId, absenceId, ifMatch, subject)
        return ResponseEntity.noContent().eTag(service.etag(rosterId, revision)).build()
    }

    @PostMapping("/rosters/{rosterId}/assignments/validate")
    fun validate(
        @PathVariable rosterId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @Valid @RequestBody request: ValidateAssignmentRequest,
        @CurrentSubject subject: String,
    ): AssignmentValidation = service.validate(rosterId, ifMatch, request.toCommand(), subject).toResponse()

    @PutMapping("/rosters/{rosterId}/slots/{slotId}/assignment")
    fun assign(
        @PathVariable rosterId: UUID,
        @PathVariable slotId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: AssignNurseRequest,
        @CurrentSubject subject: String,
    ): ResponseEntity<RosterView> {
        val result = service.assign(rosterId, slotId, ifMatch, idempotencyKey, request.toCommand(), subject)
        return ResponseEntity.ok().eTag(service.etag(result.rosterId, result.revision)).body(result.toResponse())
    }

    @DeleteMapping("/rosters/{rosterId}/slots/{slotId}/assignment")
    fun unassign(
        @PathVariable rosterId: UUID,
        @PathVariable slotId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @CurrentSubject subject: String,
    ): ResponseEntity<Void> {
        val revision = service.unassign(rosterId, slotId, ifMatch, subject)
        return ResponseEntity.noContent().eTag(service.etag(rosterId, revision)).build()
    }

    /** A16: what confirming needs now. Admin only; drafts and per-nurse hours never reach nurses. */
    @GetMapping("/rosters/{rosterId}/confirmation-check")
    fun confirmationCheck(@PathVariable rosterId: UUID, @CurrentSubject subject: String): ResponseEntity<ConfirmationCheckResponse> {
        val result = service.confirmationCheck(rosterId, subject)
        // No ETag: hour shortfalls also follow the ward policy and calendar, not only the roster revision.
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(result.toResponse())
    }

    /** A16: the acknowledgement snapshot stored with the published revision. */
    @GetMapping("/rosters/{rosterId}/confirmation")
    fun confirmation(@PathVariable rosterId: UUID, @CurrentSubject subject: String): ResponseEntity<ConfirmationRecordResponse> =
        ResponseEntity.ok().header("Cache-Control", "private, no-store").body(service.confirmation(rosterId, subject).toResponse())

    @PostMapping("/rosters/{rosterId}/confirm")
    fun confirm(
        @PathVariable rosterId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: ConfirmRosterRequest,
        @CurrentSubject subject: String,
    ): ResponseEntity<RosterSummary> {
        val result = service.confirm(rosterId, ifMatch, idempotencyKey, request.toCommand(), subject)
        return ResponseEntity.ok().eTag(service.etag(result.rosterId, result.revision)).body(result.toResponse())
    }

    @PostMapping("/rosters/{rosterId}/generation-jobs")
    fun startGeneration(
        @PathVariable rosterId: UUID,
        @RequestHeader("If-Match") ifMatch: String,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: StartGenerationRequest,
        @CurrentSubject subject: String,
    ): ResponseEntity<GenerationJob> = ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(generation.start(rosterId, ifMatch, idempotencyKey, request.toCommand(), subject).toResponse())

    @GetMapping("/generation-jobs/{jobId}")
    fun generationJob(@PathVariable jobId: UUID, @CurrentSubject subject: String): GenerationJob =
        service.getGenerationJob(jobId, subject).toResponse()

    @PostMapping("/generation-jobs/{jobId}/cancel")
    fun cancelGeneration(
        @PathVariable jobId: UUID,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @CurrentSubject subject: String,
    ): ResponseEntity<GenerationJob> = ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(service.cancelGeneration(jobId, idempotencyKey, subject).toResponse())

    @GetMapping("/wards/{wardId}/published-rosters")
    fun publishedWard(@PathVariable wardId: UUID, @RequestParam month: String, @CurrentSubject subject: String):
        ResponseEntity<PublishedWardCalendar> = ResponseEntity.ok()
            .header("Cache-Control", "private, no-store")
            .body(service.publishedWard(wardId, month, subject).toResponse())

    @GetMapping("/wards/{wardId}/published-rosters/history")
    fun publishedHistory(@PathVariable wardId: UUID, @RequestParam month: String, @CurrentSubject subject: String):
        ResponseEntity<PublishedRevisionHistory> = ResponseEntity.ok()
            .header("Cache-Control", "private, no-store")
            .body(service.publishedHistory(wardId, month, subject).toResponse())

    @GetMapping("/wards/{wardId}/published-rosters/changes")
    fun publishedWardChanges(@PathVariable wardId: UUID, @RequestParam month: String, @CurrentSubject subject: String):
        ResponseEntity<PublishedWardChanges> = ResponseEntity.ok()
            .header("Cache-Control", "private, no-store")
            .body(service.publishedWardChanges(wardId, month, subject).toResponse())

    @GetMapping("/wards/{wardId}/published-rosters/mine/changes")
    fun publishedMineChanges(@PathVariable wardId: UUID, @RequestParam month: String, @CurrentSubject subject: String):
        ResponseEntity<PublishedPersonalChanges> = ResponseEntity.ok()
            .header("Cache-Control", "private, no-store")
            .body(service.publishedMineChanges(wardId, month, subject).toResponse())

    @GetMapping("/rosters/{rosterId}/changes")
    fun draftChanges(@PathVariable rosterId: UUID, @CurrentSubject subject: String): DraftChanges =
        service.draftChanges(rosterId, subject).toResponse()

    @GetMapping("/wards/{wardId}/published-rosters/mine")
    fun publishedMine(@PathVariable wardId: UUID, @RequestParam month: String, @CurrentSubject subject: String):
        ResponseEntity<PublishedPersonalCalendar> = ResponseEntity.ok()
            .header("Cache-Control", "private, no-store")
            .body(service.publishedMine(wardId, month, subject).toResponse())
}
