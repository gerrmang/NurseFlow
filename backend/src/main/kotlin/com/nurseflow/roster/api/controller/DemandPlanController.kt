package com.nurseflow.roster.api.controller

import com.nurseflow.common.security.CurrentSubject
import com.nurseflow.roster.persistence.repository.*
import com.nurseflow.roster.application.service.RosterService
import com.nurseflow.ward.application.service.WardService
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.*
import org.springframework.http.ResponseEntity
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

data class SaveDemandPlan(@field:Valid val plan: DemandPlan, @field:Size(max=10000) val releaseSlotIds: Set<UUID> = emptySet())
@RestController
@RequestMapping("/api/v1")
class DemandPlanController(private val plans: DemandPlanRepository, private val wards: WardService, private val rosters: RosterService) {
    @GetMapping("/wards/{wardId}/demand-template")
    fun template(@PathVariable wardId: UUID,@CurrentSubject subject: String): ResponseEntity<DemandTemplate> {
        wards.requireAdmin(wardId,subject)
        return ResponseEntity.ok().header("Cache-Control","private, no-store").body(plans.template(wardId))
    }
    @PutMapping("/wards/{wardId}/demand-template")
    @Transactional
    fun saveTemplate(@PathVariable wardId: UUID,@Valid @RequestBody value: DemandTemplate,@CurrentSubject subject: String): DemandTemplate {
        wards.lockAsAdmin(wardId,subject)
        // The repository verifies active ward-owned teams and shift types while the ward lock is held.
        return plans.saveTemplate(wardId,value)
    }
    @GetMapping("/rosters/{rosterId}/demand-plan")
    fun plan(@PathVariable rosterId: UUID,@CurrentSubject subject: String): ResponseEntity<DemandPlan> = ResponseEntity.ok().header("Cache-Control","private, no-store").body(rosters.demandPlan(rosterId,subject))
    @PutMapping("/rosters/{rosterId}/demand-plan")
    fun savePlan(@PathVariable rosterId: UUID,@RequestHeader("If-Match") revision: String,@Valid @RequestBody value: SaveDemandPlan,@CurrentSubject subject: String): ResponseEntity<com.nurseflow.roster.api.dto.response.RosterSummary> {
        val result=rosters.saveDemandPlan(rosterId,revision,value.plan,value.releaseSlotIds,subject)
        return ResponseEntity.ok().eTag(rosters.etag(result.rosterId,result.revision)).body(result.toResponse())
    }
}
