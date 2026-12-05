package com.nurseflow.roster.application.service

import tools.jackson.core.type.TypeReference
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import com.nurseflow.common.error.BusinessException
import com.nurseflow.common.error.ErrorCode
import com.nurseflow.roster.api.dto.request.MAX_ROSTER_SLOTS
import com.nurseflow.roster.application.model.*
import com.nurseflow.roster.domain.model.ApprovedAbsence
import com.nurseflow.roster.domain.model.ApprovedAbsenceKind
import com.nurseflow.roster.domain.model.RosterRestDay
import com.nurseflow.roster.domain.model.RuleSeverity
import com.nurseflow.roster.domain.model.ShiftAssignment
import com.nurseflow.roster.domain.model.ShiftKind
import com.nurseflow.roster.domain.model.RestDayKind
import com.nurseflow.roster.domain.model.WorkPattern
import com.nurseflow.roster.domain.model.NightDedicatedTermStatus
import com.nurseflow.policy.application.service.NightPolicyService
import com.nurseflow.policy.domain.MonthTarget
import com.nurseflow.policy.domain.NightPolicy
import com.nurseflow.policy.domain.TargetHourCalculator
import com.nurseflow.roster.persistence.repository.NightDedicatedTermJdbcRepository
import com.nurseflow.policy.domain.TargetStatus
import com.nurseflow.roster.domain.rule.ConfirmedOffRequestRule
import com.nurseflow.roster.domain.rule.ConsecutiveWorkRule
import com.nurseflow.roster.domain.rule.CrossTeamSupportRule
import com.nurseflow.roster.domain.rule.RosterRuleValidator
import com.nurseflow.roster.domain.generation.EngineInput
import com.nurseflow.roster.domain.generation.EngineNurse
import com.nurseflow.roster.domain.generation.EngineSlot
import com.nurseflow.roster.domain.generation.EngineStop
import com.nurseflow.roster.domain.generation.GenerationEngine
import com.nurseflow.roster.domain.generation.PlacementCheck
import com.nurseflow.roster.application.model.GenerationBlocker
import com.nurseflow.roster.application.model.GenerationUnfilledSlot
import com.nurseflow.policy.persistence.repository.ShiftTypeJdbcRepository
import com.nurseflow.roster.persistence.entity.DbAbsence
import com.nurseflow.roster.persistence.entity.DbGenerationJob
import com.nurseflow.roster.persistence.entity.DbNurse
import com.nurseflow.roster.persistence.entity.DbRoster
import com.nurseflow.roster.persistence.entity.DbSlot
import com.nurseflow.roster.persistence.entity.NewSlot
import com.nurseflow.roster.persistence.entity.ShiftDefinition
import com.nurseflow.roster.persistence.repository.ConfirmationJdbcRepository
import com.nurseflow.roster.persistence.repository.RosterJdbcRepository
import com.nurseflow.roster.persistence.repository.SupportAllowanceJdbcRepository
import com.nurseflow.common.idempotency.IdempotencyKeyRaceException
import com.nurseflow.common.idempotency.MutationReplayRepository
import com.nurseflow.common.idempotency.ReplayLookup
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

data class RosterRestDays(val items: List<RosterRestDay>, val revision: Int)

@Service
class RosterService(
    private val repo: RosterJdbcRepository,
    private val mapper: JsonMapper,
    private val demandPlans: com.nurseflow.roster.persistence.repository.DemandPlanRepository,
    private val replays: MutationReplayRepository,
    private val supportAllowances: SupportAllowanceJdbcRepository,
    private val setupReadiness: SetupReadinessService,

    private val hourDiagnostics: HourDiagnosticsService,
    private val confirmations: ConfirmationJdbcRepository,
    private val policyRevisions: ShiftTypeJdbcRepository,
    private val nightPolicies: NightPolicyService,
    private val nightTerms: NightDedicatedTermJdbcRepository,
) {
    private val validator = RosterRuleValidator()
    private val diagnosticList = object : TypeReference<List<RuleDiagnostic>>() {}
    private val unfilledList = object : TypeReference<List<GenerationUnfilledSlot>>() {}

    fun etag(rosterId: UUID, revision: Int): String = "roster-$rosterId-r$revision"

    fun currentEtag(rosterId: UUID): String {
        val roster = repo.findRoster(rosterId)
            ?: throw BusinessException(ErrorCode.ROSTER_NOT_FOUND)
        return etag(roster.id, roster.revision)
    }

    @Transactional(readOnly = true)
    fun listRosters(wardId: UUID, month: String, subject: String): List<RosterSummary> {
        parseMonth(month)
        requireAdmin(wardId, subject)
        return repo.listRosterIds(wardId, month).map { summary(repo.findRoster(it)!!) }
    }

    @Transactional
    fun createRoster(wardId: UUID, request: CreateRosterRequest, subject: String, idempotencyKey: UUID): RosterView {
        parseMonth(request.month)
        requireAdmin(wardId, subject)
        if (!repo.lockWard(wardId)) throw BusinessException(ErrorCode.WARD_NOT_FOUND)
        requireAdmin(wardId, subject)
        val action = "create-roster:$wardId"
        replayView(idempotencyKey, action, request)?.let { return it }
        if (repo.draftExistsForMonth(wardId, request.month)) {
            throw BusinessException(ErrorCode.DRAFT_EXISTS)
        }
        // A17 (decision 18): with a published roster the admin's new draft is a revision draft. It starts as a copy of
        // that roster (demand, placement and locks, absences, rest days) and above its revision; the published roster
        // stays in force until the draft is confirmed. Each slot's code, kind and times come together from the
        // shift type's current settings, like any draft slot (see [revisionSlot]).
        val published = repo.activePublished(wardId, request.month)
        val publishedAbsences = published?.let { repo.absences(it.id) }.orEmpty()
        val id = UUID.randomUUID()
        // Above every revision the month has had, not only the active one's, so no publication number repeats.
        repo.insertRoster(id, wardId, request.month, published?.let { repo.maxRevision(wardId, request.month) + 1 } ?: 1, published?.id)
        published?.let { source ->
            val shifts = mutableMapOf<UUID, ShiftDefinition?>()
            repo.slots(source.id).forEach { slot ->
                repo.insertSlot(id, revisionSlot(slot, shifts.getOrPut(slot.shiftTypeId) { repo.findShiftDefinition(slot.shiftTypeId, wardId) }, source.zone),
                    slot.nurseId, slot.locked)
            }
        }
        publishedAbsences.forEach { absence ->
            repo.insertAbsence(UUID.randomUUID(), id, absence.nurseId, absence.kind, absence.startsAt, absence.endsAt)
        }
        published?.let { repo.copyRestDays(it.id, id); demandPlans.copyPlan(it.id,id) }
        if (published == null) {
            val template = demandPlans.template(wardId)
            if (template.rows.isNotEmpty()) {
                val plan = com.nurseflow.roster.persistence.repository.DemandPlan(template.rows)
                replaceRequirements(id, "\"" + etag(id,1) + "\"", ReplaceRequirementsRequest(demandPlans.expand(wardId,request.month,plan)),subject)
                demandPlans.savePlan(id,plan)
            }
        }
        return view(repo.findRoster(id)!!).also { recordReplay(idempotencyKey, action, request, it) }
    }

    @Transactional(readOnly = true)
    fun demandPlan(id: UUID, subject: String): com.nurseflow.roster.persistence.repository.DemandPlan {
        visibleToAdmin(id,subject)
        return demandPlans.plan(id) ?: com.nurseflow.roster.persistence.repository.DemandPlan()
    }

    @Transactional
    fun saveDemandPlan(id: UUID, ifMatch: String, plan: com.nurseflow.roster.persistence.repository.DemandPlan, release: Set<UUID>, subject: String): RosterSummary {
        val roster = lockedDraft(id,ifMatch,subject)
        val result = replaceRequirements(id,ifMatch,ReplaceRequirementsRequest(demandPlans.expand(roster.wardId,roster.month,plan)),subject,true,release)
        demandPlans.savePlan(id,plan)
        return result
    }

    /**
     * Discards a draft. For a revision draft this is "back to the published roster": the published roster was never
     * touched, so nurses keep seeing it, and the next edit starts a fresh copy of it. Not while placement runs.
     */
    @Transactional
    fun discardDraft(rosterId: UUID, ifMatch: String, subject: String) {
        val roster = lockedDraft(rosterId, ifMatch, subject)
        if (repo.pendingGenerationCount(roster.id) > 0) throw BusinessException(ErrorCode.GENERATION_ALREADY_RUNNING)
        repo.deleteDraft(roster.id)
    }

    @Transactional(readOnly = true)
    fun getRoster(rosterId: UUID, subject: String): RosterView {
        val roster = visibleToAdmin(rosterId, subject)
        return view(roster)
    }

    @Transactional
    fun replaceRequirements(
        rosterId: UUID, ifMatch: String, request: ReplaceRequirementsRequest, subject: String,
        preserveAssignments: Boolean = false, releaseSlotIds: Set<UUID> = emptySet(),
    ): RosterSummary {
        val roster = lockedDraft(rosterId, ifMatch, subject)
        if (request.items.size > 1000 || request.items.any {
                it.requiredCount !in 0..100 ||
                    it.requiredQualifications.size > 50 || it.requiredQualifications.any { q -> q.length !in 1..64 }
            }) {
            throw BusinessException(ErrorCode.INVALID_REQUIREMENTS)
        }
        if (request.items.map { Triple(it.date, it.shiftTypeId, it.teamId) }.toSet().size != request.items.size) {
            throw BusinessException(ErrorCode.DUPLICATE_REQUIREMENT)
        }
        if (request.items.sumOf { it.requiredCount } > MAX_ROSTER_SLOTS) {
            throw BusinessException(ErrorCode.TOO_MANY_SLOTS)
        }
        if (!preserveAssignments && repo.slots(roster.id).any { it.nurseId != null }) {
            throw BusinessException(ErrorCode.ASSIGNMENTS_EXIST)
        }
        val month = parseMonth(roster.month)
        val teamIds = repo.activeTeamIds(roster.wardId)
        val newSlots = request.items.flatMap { item ->
            val teamId = item.teamId
            if (teamId != null && teamId !in teamIds) throw BusinessException(ErrorCode.TEAM_NOT_FOUND)
            if (teamId == null && item.requiredCount > 0 && teamIds.isNotEmpty()) {
                throw BusinessException(ErrorCode.TEAM_REQUIRED_FOR_DEMAND)
            }
            if (YearMonth.from(item.date) != month) {
                throw BusinessException(ErrorCode.DATE_OUTSIDE_ROSTER)
            }
            val shift = repo.findShiftDefinition(item.shiftTypeId, roster.wardId)
                ?: throw BusinessException(ErrorCode.SHIFT_TYPE_NOT_FOUND)
            val (start, end) = shiftInterval(item.date, shift, roster.zone)
            val qualifications = item.requiredQualifications.distinct()
            if (teamId != null && item.requiredCount > 0 && shift.kind == ShiftKind.OTHER) {
                throw BusinessException(ErrorCode.INVALID_REQUIREMENTS, safeDetail = "팀별 인력 수요는 D/E/N 근무 유형만 사용할 수 있습니다.")
            }
            List(item.requiredCount) { index ->
                NewSlot(item.date, item.shiftTypeId, shift.code, shift.kind, start, end,
                    qualifications, teamId, teamId != null && index == 0)
            }
        }
        if (!preserveAssignments) {
            repo.deleteSlots(roster.id)
            newSlots.forEach { repo.insertSlot(roster.id, it) }
        } else {
            val old = repo.slots(roster.id)
            if (releaseSlotIds.any { id -> old.none { it.id == id && !it.locked && it.nurseId != null } }) throw BusinessException(ErrorCode.INVALID_REQUIREMENTS)
            val groups = newSlots.groupBy { Triple(it.date,it.shiftTypeId,it.teamId) }
            val oldGroups = old.groupBy { Triple(it.date,it.shiftTypeId,it.teamId) }
            (groups.keys + oldGroups.keys).forEach { key ->
                val desired = groups[key].orEmpty()
                val existing = oldGroups[key].orEmpty()
                val retained = existing.filter { it.id !in releaseSlotIds }.sortedWith(compareByDescending<DbSlot> { it.nurseId != null }.thenByDescending { it.seniorRequired }).take(desired.size)
                if (existing.count { it.id in releaseSlotIds } > (existing.size-desired.size).coerceAtLeast(0)) throw BusinessException(ErrorCode.INVALID_REQUIREMENTS)
                val removed = existing.filter { it !in retained }
                if (removed.any { it.locked || (it.nurseId != null && it.id !in releaseSlotIds) }) throw BusinessException(ErrorCode.ASSIGNMENTS_EXIST)
                if (retained.any { desired.first().requiredQualifications.isNotEmpty() && it.requiredQualifications != desired.first().requiredQualifications.toSet() }) throw BusinessException(ErrorCode.INVALID_REQUIREMENTS)
                removed.forEach { repo.deleteSlot(roster.id,it.id) }
                val senior = retained.firstOrNull { it.seniorRequired } ?: retained.firstOrNull { it.nurseId == null }
                if (desired.firstOrNull()?.seniorRequired == true && retained.isNotEmpty() && retained.size == desired.size && senior == null) throw BusinessException(ErrorCode.ASSIGNMENTS_EXIST)
                retained.forEach { repo.setSeniorRequired(roster.id,it.id,desired.first().seniorRequired && it.id == senior?.id) }
                desired.drop(retained.size).forEachIndexed { index, slot -> repo.insertSlot(roster.id,slot.copy(seniorRequired=slot.teamId != null && senior == null && index == 0,requiredQualifications=slot.requiredQualifications.ifEmpty { existing.firstOrNull()?.requiredQualifications?.toList().orEmpty() })) }
            }
        }
        demandPlans.clearPlan(roster.id)
        repo.increment(roster.id)
        return summary(repo.findRoster(roster.id)!!)
    }

    @Transactional(readOnly = true)
    fun listAbsences(rosterId: UUID, subject: String): List<ApprovedAbsenceView> {
        visibleToAdmin(rosterId, subject)
        return repo.absences(rosterId).map(::absenceView)
    }

    @Transactional(readOnly = true)
    fun listRestDays(rosterId: UUID, subject: String): RosterRestDays {
        val roster = visibleToAdmin(rosterId, subject)
        return RosterRestDays(repo.restDays(rosterId), roster.revision)
    }

    @Transactional
    fun replaceRestDays(rosterId: UUID, ifMatch: String, items: List<RosterRestDay>, subject: String, unassignSlotIds: List<UUID> = emptyList()): RosterRestDays {
        val roster = lockedDraft(rosterId, ifMatch, subject)
        if (items.size > 10_000 || items.distinctBy { it.nurseId to it.date }.size != items.size ||
            unassignSlotIds.size > 10_000 || unassignSlotIds.distinct().size != unassignSlotIds.size) {
            throw BusinessException(ErrorCode.INVALID_REST_DAYS)
        }
        val month = YearMonth.parse(roster.month)
        if (items.any { YearMonth.from(it.date) != month }) throw BusinessException(ErrorCode.DATE_OUTSIDE_ROSTER)
        if (items.isNotEmpty()) {
            val nurseIds = repo.wardNurseIds(roster.wardId)
            if (items.any { it.nurseId !in nurseIds }) throw BusinessException(ErrorCode.NURSE_NOT_FOUND)
        }
        val slots = repo.slots(rosterId).associateBy { it.id }
        // Only placements explicitly replaced by a rest day may be released, under the same lock/transaction.
        val released = unassignSlotIds.map { id ->
            val slot = slots[id] ?: throw BusinessException(ErrorCode.SLOT_NOT_FOUND)
            if (slot.nurseId == null || items.none { it.nurseId == slot.nurseId && it.date == slot.date })
                throw BusinessException(ErrorCode.INVALID_REST_DAYS)
            slot
        }
        val existing = repo.restDays(rosterId)
        // A19b: saving a suggested SOF unchanged keeps it marked as suggested.
        val suggested = existing.filter { it.suggested }.map { Triple(it.nurseId, it.date, it.kind) }.toSet()
        val marked = items.map { it.copy(suggested = Triple(it.nurseId, it.date, it.kind) in suggested) }
        if (marked.toSet() == existing.toSet() && released.isEmpty()) return RosterRestDays(existing, roster.revision)
        released.forEach { repo.unassignSlot(it.id, rosterId) }
        val workDays = repo.slots(rosterId).mapNotNull { it.nurseId?.let { nurseId -> nurseId to it.date } }.toSet()
        val annualLeave = (repo.absences(rosterId) + repo.adjacentPublishedAbsences(roster.wardId, roster.month))
            .filter { it.kind == ApprovedAbsenceKind.APPROVED_LEAVE.name }.groupBy { it.nurseId }
        if (marked.any { rest ->
                (rest.nurseId to rest.date) in workDays ||
                    annualLeave[rest.nurseId]?.any { rest.conflictsWith(it, roster.zone) } == true
            }) throw BusinessException(ErrorCode.REST_DAY_CONFLICT)
        repo.replaceRestDays(rosterId, marked)
        repo.markDraftForRevalidation(rosterId)
        return RosterRestDays(repo.restDays(rosterId), roster.revision + 1)
    }

    /**
     * For a draft made before rosters stated OFF (or edited by hand since): puts an OF on every active nurse's day that has
     * no shift, rest day or annual leave, as automatic placement does. Existing rest days and shifts are kept. The OFs are
     * marked suggested, so a later placement may replace them like any it put in itself.
     */
    @Transactional
    fun fillOffRestDays(rosterId: UUID, ifMatch: String, subject: String): RosterRestDays {
        val roster = lockedDraft(rosterId, ifMatch, subject)
        val added = fillOff(roster, repo.slots(rosterId), repo.activeNurses(roster.wardId).map { it.id })
        if (added.isEmpty()) return RosterRestDays(repo.restDays(rosterId), roster.revision)
        repo.insertRestDays(rosterId, added)
        repo.markDraftForRevalidation(rosterId)
        return RosterRestDays(repo.restDays(rosterId), roster.revision + 1)
    }

    @Transactional
    fun addAbsence(
        rosterId: UUID, ifMatch: String, idempotencyKey: UUID, input: ApprovedAbsenceInput, subject: String,
    ): AbsenceMutation {
        val roster = lockAuthorizedRoster(rosterId, subject)
        val action = "add-absence:$rosterId"
        val payload = ifMatch to input
        replay(idempotencyKey, action, payload, AbsenceMutation::class.java)?.let { return it }
        checkRevision(roster, ifMatch)
        ensureDraft(roster)
        validateAbsence(roster, input)
        val id = UUID.randomUUID()
        repo.insertAbsence(id, roster.id, input.nurseId, input.kind, input.startsAt, input.endsAt)
        repo.increment(roster.id)
        val result = AbsenceMutation(
            ApprovedAbsenceView(id, input.nurseId, input.kind, input.startsAt, input.endsAt),
            roster.revision + 1,
        )
        recordReplay(idempotencyKey, action, payload, result)
        return result
    }

    @Transactional
    fun updateAbsence(
        rosterId: UUID, absenceId: UUID, ifMatch: String, input: ApprovedAbsenceInput, subject: String,
    ): AbsenceMutation {
        val roster = lockedDraft(rosterId, ifMatch, subject)
        if (repo.absences(roster.id).none { it.id == absenceId }) {
            throw BusinessException(ErrorCode.ABSENCE_NOT_FOUND)
        }
        validateAbsence(roster, input)
        repo.updateAbsence(absenceId, roster.id, input.nurseId, input.kind, input.startsAt, input.endsAt)
        repo.increment(roster.id)
        return AbsenceMutation(
            ApprovedAbsenceView(absenceId, input.nurseId, input.kind, input.startsAt, input.endsAt),
            roster.revision + 1,
        )
    }

    @Transactional
    fun deleteAbsence(rosterId: UUID, absenceId: UUID, ifMatch: String, subject: String): Int {
        val roster = lockedDraft(rosterId, ifMatch, subject)
        if (!repo.deleteAbsence(absenceId, roster.id)) {
            throw BusinessException(ErrorCode.ABSENCE_NOT_FOUND)
        }
        repo.increment(roster.id)
        return roster.revision + 1
    }

    @Transactional(readOnly = true)
    fun validate(rosterId: UUID, ifMatch: String, input: ValidateAssignmentRequest, subject: String): AssignmentValidation {
        val roster = visibleToAdmin(rosterId, subject)
        checkRevision(roster, ifMatch)
        if (roster.status != "DRAFT") throw BusinessException(ErrorCode.NOT_DRAFT)
        val slot = repo.slots(roster.id).firstOrNull { it.id == input.slotId }
            ?: throw BusinessException(ErrorCode.SLOT_NOT_FOUND)
        val violations = manualViolations(roster, slot, input.nurseId).first
        return AssignmentValidation(violations.isEmpty(), violations, rosterRevision = roster.revision)
    }

    @Transactional
    fun assign(
        rosterId: UUID, slotId: UUID, ifMatch: String, idempotencyKey: UUID,
        input: AssignNurseRequest, subject: String,
    ): RosterView {
        val roster = lockAuthorizedRoster(rosterId, subject)
        val action = "assign:$rosterId:$slotId"
        val payload = ifMatch to input
        replayView(idempotencyKey, action, payload)?.let { return it }
        checkRevision(roster, ifMatch)
        ensureDraft(roster)
        val slots = repo.slots(roster.id)
        val slot = slots.firstOrNull { it.id == slotId }
            ?: throw BusinessException(ErrorCode.SLOT_NOT_FOUND)
        // A move: the nurse's own slot that day is released in this transaction, so a refused placement keeps it.
        input.moveFromSlotId?.let { fromId ->
            val from = slots.firstOrNull { it.id == fromId }
            if (from == null || fromId == slotId || from.nurseId != input.nurseId || from.date != slot.date) {
                throw BusinessException(ErrorCode.SLOT_NOT_FOUND)
            }
            repo.unassignSlot(fromId, roster.id)
        }
        val (violations, autoOff) = manualViolations(roster, slot, input.nurseId, input.clearRestDay)
        if (violations.isNotEmpty()) {
            throw BusinessException(ErrorCode.RULE_VIOLATION, ruleViolations = violations)
        }
        autoOff?.let { repo.deleteRestDays(roster.id, listOf(it)) }
        repo.assignSlot(slotId, roster.id, input.nurseId, input.locked)
        repo.increment(roster.id)
        return view(repo.findRoster(roster.id)!!).also { recordReplay(idempotencyKey, action, payload, it) }
    }

    @Transactional
    fun unassign(rosterId: UUID, slotId: UUID, ifMatch: String, subject: String): Int {
        val roster = lockedDraft(rosterId, ifMatch, subject)
        if (!repo.unassignSlot(slotId, roster.id)) {
            throw BusinessException(ErrorCode.SLOT_NOT_FOUND)
        }
        repo.increment(roster.id)
        return roster.revision + 1
    }

    /**
     * What confirming this roster would need now (A16): hard violations that block it, and the unfilled slots and
     * target-hour shortfalls the admin must acknowledge one by one. Read only; the confirm recomputes it.
     */
    @Transactional(readOnly = true)
    fun confirmationCheck(rosterId: UUID, subject: String): ConfirmationCheck {
        val roster = visibleToAdmin(rosterId, subject)
        val slots = repo.slots(roster.id)
        val violations = if (roster.status == "DRAFT" && slots.isNotEmpty()) blockingViolations(roster, slots) else emptyList()
        return diagnose(roster, slots, violations, subject)
    }

    /** The acknowledgement snapshot stored when this roster was published (A16). Admin only. */
    @Transactional(readOnly = true)
    fun confirmation(rosterId: UUID, subject: String): ConfirmationRecord {
        val roster = visibleToAdmin(rosterId, subject)
        val stored = confirmations.find(roster.id) ?: throw BusinessException(ErrorCode.CONFIRMATION_RECORD_NOT_FOUND)
        return ConfirmationRecord(
            roster.id, roster.month, stored.revision, stored.confirmedAt,
            stored.generalUnfilled, stored.seniorUnfilled, stored.hourShortfalls,
        )
    }

    @Transactional
    fun confirm(
        rosterId: UUID, ifMatch: String, idempotencyKey: UUID,
        request: ConfirmRosterRequest, subject: String,
    ): RosterSummary {
        val roster = lockAuthorizedRoster(rosterId, subject)
        val action = "confirm:$rosterId"
        val payload = ifMatch to request
        replay(idempotencyKey, action, payload, RosterSummary::class.java)?.let { return it }
        checkRevision(roster, ifMatch)
        ensureDraft(roster)
        val currentSlots = repo.slots(roster.id)
        if (currentSlots.isEmpty()) {
            throw BusinessException(ErrorCode.ROSTER_REQUIREMENTS_REQUIRED)
        }
        // Hard rules first: no acknowledgement can publish a roster that breaks one.
        val violations = blockingViolations(roster, currentSlots)
        if (violations.isNotEmpty()) {
            throw BusinessException(
                ErrorCode.RULE_VIOLATION, ruleViolations = violations,
                safeDetail = "확정 전에 근무 배치를 수정해 주세요.",
            )
        }
        val check = diagnose(roster, currentSlots, violations, subject)
        requireAcknowledged(check, request.acknowledgements)
        val publishedAt = Instant.now()
        repo.deactivatePublished(roster.wardId, roster.month)
        repo.publishRoster(roster.id, publishedAt, subject)
        val published = repo.findRoster(roster.id)!!
        confirmations.insert(
            roster.id, published.revision, subject, publishedAt,
            check.generalUnfilled, check.seniorUnfilled, check.hourShortfalls,
        )
        return summary(published).also { recordReplay(idempotencyKey, action, payload, it) }
    }

    @Transactional
    fun startGeneration(
        rosterId: UUID, ifMatch: String, idempotencyKey: UUID,
        request: StartGenerationRequest, subject: String,
    ): GenerationJob {
        val roster = lockAuthorizedRoster(rosterId, subject)
        val action = "start-generation:$rosterId"
        val payload = ifMatch to request
        replay(idempotencyKey, action, payload, GenerationJob::class.java)?.let { return it }
        checkRevision(roster, ifMatch)
        ensureDraft(roster)
        if (request.timeLimitSeconds !in 1..600) {
            throw BusinessException(ErrorCode.INVALID_TIME_LIMIT)
        }
        if (repo.pendingGenerationCount(rosterId) > 0) {
            throw BusinessException(ErrorCode.GENERATION_ALREADY_RUNNING)
        }
        val all = repo.slots(rosterId)
        if (all.size > 2000) throw BusinessException(ErrorCode.GENERATION_TOO_LARGE)
        if (repo.activeNurseCount(roster.wardId) > 200) {
            throw BusinessException(ErrorCode.GENERATION_TOO_LARGE, safeDetail = "자동배치 한도는 활성 간호사 200명입니다.")
        }
        // A18: required settings must exist before generation; senior and other notices never block.
        setupReadiness.requireReadyForGeneration(roster)
        val policyRevision = policyRevisions.policyRevision(roster.wardId)
        val job = GenerationJob(
            UUID.randomUUID(), rosterId, "QUEUED", roster.revision, Instant.now(), progressPercent = 0,
            sourcePolicyRevision = policyRevision,
        )
        repo.insertGenerationJob(
            job.jobId, rosterId, subject, roster.revision,
            request.preserveLockedAssignments, request.timeLimitSeconds, job.createdAt, policyRevision,
            generationInputHash(roster),
        )
        recordReplay(idempotencyKey, action, payload, job)
        return job
    }

    @Transactional(readOnly = true)
    fun getGenerationJob(jobId: UUID, subject: String): GenerationJob {
        val rosterId = repo.jobRosterId(jobId)
            ?: throw BusinessException(ErrorCode.GENERATION_JOB_NOT_FOUND)
        visibleToAdmin(rosterId, subject)
        return readGenerationJob(jobId)
            ?: throw BusinessException(ErrorCode.GENERATION_JOB_NOT_FOUND)
    }

    @Transactional
    fun cancelGeneration(jobId: UUID, idempotencyKey: UUID, subject: String): GenerationJob {
        val rosterId = repo.jobRosterId(jobId)
            ?: throw BusinessException(ErrorCode.GENERATION_JOB_NOT_FOUND)
        val roster = visibleToAdmin(rosterId, subject)
        val action = "cancel-generation:$jobId"
        // Only the job row, never the ward lock: a running generation holds the ward lock until it saves its
        // result, so cancelling must be able to record the signal meanwhile. The role is checked again after
        // this lock so a revocation committed while waiting still stops a revoked admin. The replay is read after
        // both, so a revoked admin gets none and a same-key retry that waited here gets the first result.
        repo.lockGenerationJob(jobId)
        requireAdmin(roster.wardId, subject)
        replay(idempotencyKey, action, jobId, GenerationJob::class.java)?.let { return it }
        val job = readGenerationJob(jobId)
            ?: throw BusinessException(ErrorCode.GENERATION_JOB_NOT_FOUND)
        if (job.status !in setOf("QUEUED", "RUNNING")) {
            throw BusinessException(ErrorCode.GENERATION_NOT_CANCELLABLE)
        }
        if (job.status == "QUEUED") repo.cancelQueuedJob(jobId) else repo.requestCancel(jobId)
        val result = readGenerationJob(jobId)!!
        recordReplay(idempotencyKey, action, jobId, result)
        return result
    }

    @Transactional
    fun markGenerationRunning(jobId: UUID): Boolean = repo.markRunning(jobId)

    @Transactional
    fun failGeneration(jobId: UUID) = repo.markFailed(jobId)

    @Transactional
    fun processGeneration(jobId: UUID) {
        val initial = readGenerationJob(jobId) ?: return
        if (initial.status != "RUNNING") return
        val requestedBy = repo.generationRequestedBy(jobId)
        val roster = lockAuthorizedRoster(initial.rosterId, requestedBy)
        if (roster.status != "DRAFT" || roster.revision != initial.sourceRosterRevision) {
            finishFailedUnlessCancelled(
                jobId, listOf(RuleDiagnostic("STALE_ROSTER_REVISION", "HARD", "근무표가 변경되어 자동배치를 적용하지 않았습니다.")),
            )
            return
        }
        // A19a: the input is pinned to the policy revision the job was accepted with.
        if (initial.sourcePolicyRevision != null && policyRevisions.policyRevision(roster.wardId) != initial.sourcePolicyRevision) {
            finishFailedUnlessCancelled(
                jobId, listOf(RuleDiagnostic("STALE_POLICY_REVISION", "HARD", "병동 정책이 변경되어 자동배치를 적용하지 않았습니다.")),
            )
            return
        }
        // A18: a required setting can disappear while the job waits (e.g. the last rosterable nurse deactivated).
        // Checked again under the ward lock, before any assignment is cleared, so the draft stays as it was.
        val setupMissing = setupReadiness.blockingDiagnostics(roster)
        if (setupMissing.isNotEmpty()) {
            finishFailedUnlessCancelled(jobId, setupMissing)
            return
        }
        // A19a, after the setup check (its diagnostics are more specific): nurse settings, off requests and
        // neighbouring published months can change without moving the draft revision; any change since the job was
        // accepted leaves the draft as it is.
        // The calendar is read once and used for this check and for placement: imported public holidays are not
        // ward-locked, so a second read could see a holiday the check never saw.
        val calendar = hourDiagnostics.monthTarget(roster)
        val sourceInputHash = repo.readGenerationJob(jobId)?.sourceInputHash
        if (sourceInputHash != null && generationInputHash(roster, calendar) != sourceInputHash) {
            finishFailedUnlessCancelled(
                jobId, listOf(RuleDiagnostic("STALE_GENERATION_INPUT", "HARD", "간호사 설정이나 희망 오프가 바뀌어 자동배치를 적용하지 않았습니다.")),
            )
            return
        }
        val allSlots = repo.slots(roster.id)
        val preserveLocked = repo.preserveLocked(jobId)
        val preserved = allSlots.filter { it.nurseId != null && it.locked && preserveLocked }
        val removedIds = allSlots.filter { it.nurseId != null && it !in preserved }.map { it.id }.toSet()
        val nurses = repo.activeNurses(roster.wardId)
        val nurseMap = nurses.associateBy { it.id }
        val absenceConflicts = draftAbsenceConflicts(roster)
        fun preservedViolations(context: ValidationContext): List<RuleDiagnostic> {
            val kept = context.assignments.filterNot { it.assignmentId in removedIds }
            return absenceConflicts + draftRestConflicts(roster, context) + preserved.flatMap { slot ->
                val nurse = nurseMap[slot.nurseId]
                val candidate = slot.assignment()!!
                if (nurse == null || !nurse.qualifications.containsAll(slot.requiredQualifications)) {
                    listOf(RuleDiagnostic("LOCKED_ASSIGNMENT_INVALID", "HARD", "고정 배치가 현재 자격 또는 활성 상태와 맞지 않습니다.", slot.date))
                } else {
                    teamViolations(slot, nurse, context.crossTeam) + validator.validate(
                        candidate, kept, context.absences, nurse.workPattern, context.consecutiveWork, context.confirmedOffs,
                    ).map(RuleDiagnostic::from)
                }
            }
        }
        // The time limit and cancellation cover everything done under the ward lock from here on.
        val deadline = System.nanoTime() + repo.timeLimitNanos(jobId)
        val stopSignal = {
            when {
                repo.generationCancelled(jobId) -> EngineStop.CANCELLED
                System.nanoTime() >= deadline -> EngineStop.TIME_LIMIT
                else -> null
            }
        }
        // The SOF days the last run suggested are replaced by this one, so they do not block placement. One that
        // overlaps approved leave (e.g. leave published since) can never stay, so all of those go first, together.
        // Of the rest, one that what stays relies on (a locked shift, or a run of work across neighbouring
        // published months) is kept: each is dropped only when every hard rule over what stays holds without it.
        // The database is read once; each trial only rebuilds the rest-day rules.
        val source = loadValidationSource(roster, allSlots)
        val suggestedRests = source.rests.filter { it.suggested }.sortedWith(compareBy({ it.date }, { it.nurseId.toString() }))
        val dropped = suggestedRests.filter { source.leaveConflict(it, roster) }.toMutableSet()
        if (preservedViolations(source.context(roster, dropped + suggestedRests)).isEmpty()) {
            // Common case: nothing that stays needs any suggested SOF.
            dropped += suggestedRests
        } else {
            for (rest in suggestedRests.filter { it !in dropped }) {
                // Out of time or cancelled: the remaining suggestions stay as they are.
                if (stopSignal() != null) break
                if (preservedViolations(source.context(roster, dropped + rest)).isEmpty()) dropped += rest
            }
        }
        // Out of time or cancelled before placement starts: the draft, its assignments and SOF days stay as they are.
        stopSignal()?.let {
            finishStoppedBeforePlacement(jobId, it)
            return
        }
        val context = source.context(roster, dropped, openMonth = true)
        val assignments = context.assignments.filterNot { it.assignmentId in removedIds }.toMutableList()
        val preexistingViolations = preservedViolations(source.context(roster, dropped))
        if (preexistingViolations.isNotEmpty()) {
            finishFailedUnlessCancelled(jobId, preexistingViolations.distinctBy { it.code to it.affectedDate })
            return
        }
        val toFill = allSlots.filter { it !in preserved }
        val slotById = allSlots.associateBy { it.id }
        val absencesByNurse = context.absences.groupBy { it.nurseId }
        // The same hard-rule judgement as manual assignment, validation and confirmation (candidateViolations).
        val check = PlacementCheck { slot, nurse, own ->
            val db = slotById.getValue(slot.id)
            val dbNurse = nurseMap.getValue(nurse.id)
            buildList {
                if (!dbNurse.qualifications.containsAll(db.requiredQualifications)) add("QUALIFICATION_MISSING")
                teamViolations(db, dbNurse, context.crossTeam).forEach { add(it.code) }
                validator.validate(
                    slot.assign(nurse.id), own, absencesByNurse[nurse.id].orEmpty(), dbNurse.workPattern,
                    context.consecutiveWork, context.confirmedOffs,
                ).forEach { add(it.code) }
            }
        }
        val soft = softGoals(roster, nurses, calendar, dropped.map { it.nurseId to it.date }.toSet())
        val result = GenerationEngine(check).run(
            EngineInput(
                slots = toFill.map(soft::slot),
                nurses = soft.nurses,
                fixed = assignments,
                initialCounts = preserved.groupingBy { it.nurseId!! }.eachCount(),
                requestedOffs = context.requestedOffs,
                kept = preserved.map { soft.slot(it) to it.nurseId!! },
            ),
            stopSignal,
        )
        val selected = result.selected
        val cancelled = result.stopped == EngineStop.CANCELLED
        val timedOut = result.stopped == EngineStop.TIME_LIMIT
        if (cancelRequestedUnderJobLock(jobId) || cancelled) {
            finishGeneration(jobId, "CANCELLED", null, null, emptyList())
            return
        }
        // Stopped before placing anything (the limit ran out as placement began): replacing the draft with an empty
        // one would only lose the admin's assignments.
        if (timedOut && selected.isEmpty()) {
            finishStoppedBeforePlacement(jobId, EngineStop.TIME_LIMIT)
            return
        }
        if (preserveLocked) repo.clearUnlockedAssignments(roster.id) else repo.clearAllAssignments(roster.id)
        selected.forEach { (slotId, nurseId) -> repo.assignSlot(slotId, roster.id, nurseId, false) }
        repo.deleteRestDays(roster.id, dropped.toList())
        val placedSlots = repo.slots(roster.id)
        val (sofSuggestions, sofDiagnostics) = suggestSof(roster, placedSlots, soft)
        repo.insertRestDays(roster.id, sofSuggestions)
        val (offSuggestions, offDiagnostics) = suggestOff(roster, placedSlots, soft)
        repo.insertRestDays(roster.id, offSuggestions)
        repo.insertRestDays(roster.id, fillOff(roster, placedSlots, soft.nurses.map { it.id }))
        val finalSlots = placedSlots
        val finalContext = loadValidationContext(roster, finalSlots)
        val nurseCache = mutableMapOf<UUID, DbNurse?>()
        val finalViolations = finalSlots.filter { it.nurseId != null }.flatMap { slot ->
            candidateViolations(roster, slot, slot.nurseId!!, finalContext, nurseCache)
        } + draftAbsenceConflicts(roster) + draftRestConflicts(roster, finalContext)
        if (finalViolations.isNotEmpty()) {
            throw IllegalStateException("Automatic roster assignment failed final hard-rule validation")
        }
        repo.increment(roster.id)
        val staffing = staffing(finalSlots)
        val diagnostics = finalSlots.filter { it.nurseId == null }.map {
            if (it.seniorRequired) RuleDiagnostic("SENIOR_UNFILLED", "SOFT", "선임 필수 칸이 비어 있습니다.", it.date)
            else RuleDiagnostic("UNFILLED_SLOT", "SOFT", "현재 배치 순서와 필수 규칙으로 채우지 못한 칸입니다.", it.date)
        }.distinctBy { it.code to it.affectedDate } + unmetOffRequests(selected, finalSlots, finalContext) +
            careerMixDiagnostics(finalSlots, soft) + dedicatedNightDiagnostics(finalSlots, soft) + sofDiagnostics + offDiagnostics + if (timedOut) {
            listOf(RuleDiagnostic("TIME_LIMIT_REACHED", "SOFT", "제한 시간에 도달해 남은 칸은 검토가 필요합니다."))
        } else {
            emptyList()
        }
        val status = when {
            timedOut -> "TIMED_OUT"
            staffing.unfilled > 0 -> "PARTIAL"
            else -> "COMPLETED"
        }
        val unfilled = result.unfilled.map { cause ->
            val slot = slotById.getValue(cause.slotId)
            GenerationUnfilledSlot(
                slot.id, slot.date, slot.shiftTypeId, slot.shiftCode, slot.teamId, slot.seniorRequired, cause.candidateCount,
                cause.reason, GenerationEngine.message(cause.reason), cause.blockers.map { GenerationBlocker(it.first, it.second) },
            )
        }
        finishGeneration(jobId, status, roster.revision + 1, staffing, diagnostics, GenerationEngine.NAME, unfilled)
    }

    @Transactional(readOnly = true)
    fun publishedWard(wardId: UUID, month: String, subject: String): PublishedWardCalendar {
        parseMonth(month)
        requireWardView(wardId, subject)
        val roster = repo.activePublished(wardId, month)
            ?: throw BusinessException(ErrorCode.PUBLISHED_ROSTER_NOT_FOUND)
        val v = view(roster)
        val names = repo.nurseNames(wardId)
        val rests = repo.restDays(roster.id).map { PublishedRestDay(it.nurseId, names[it.nurseId] ?: "간호사", it.date, it.kind.name) }
        // Other nurses' absences stay private to admins; a nurse sees only their own leave in the ward table.
        val admin = "WARD_ADMIN" in repo.memberships(wardId, subject)
        val viewer = if (admin) null else repo.findNurseIdBySubject(wardId, subject)
        val leave = leaveDays(roster).filter { admin || (viewer != null && it.first == viewer) }
            .map { (nurse, day) -> PublishedLeaveDay(nurse, names[nurse] ?: "간호사", day.first, day.second) }
        val shown = v.slots.mapNotNull { it.assignment?.nurseId }.toSet() + rests.map { it.nurseId } + leave.map { it.nurseId }
        val members = repo.calendarMembers(wardId).filter { it.rosterable || it.nurseId in shown }
            .map { PublishedMember(it.nurseId, it.displayName, it.teamId, it.teamName) }
        return PublishedWardCalendar(wardId, month, roster.revision, roster.zone.id, v.staffing, v.slots, rests, members = members, leaveDays = leave)
    }

    @Transactional(readOnly = true)
    fun publishedMine(wardId: UUID, month: String, subject: String): PublishedPersonalCalendar {
        parseMonth(month)
        requireMember(wardId, subject)
        val nurseId = repo.findNurseIdBySubject(wardId, subject)
            ?: throw BusinessException(ErrorCode.NURSE_IDENTITY_REQUIRED)
        val roster = repo.activePublished(wardId, month)
            ?: throw BusinessException(ErrorCode.PUBLISHED_ROSTER_NOT_FOUND)
        val own = repo.slots(roster.id).filter { it.nurseId == nurseId }
            .map { PersonalAssignment(it.date, it.shiftCode, it.startsAt, it.endsAt) }
        val rests = repo.restDays(roster.id).filter { it.nurseId == nurseId }.map { PersonalRestDay(it.date, it.kind.name) }
        val leave = leaveDays(roster).filter { it.first == nurseId }.map { PersonalLeaveDay(it.second.first, it.second.second) }
        return PublishedPersonalCalendar(wardId, month, roster.revision, roster.zone.id, own, rests, leave)
    }

    /**
     * The month's dates each approved absence covers in the ward's time zone, one per nurse and date. A date with both a
     * VY and a half-day shows VY.
     */
    private fun leaveDays(roster: DbRoster): List<Pair<UUID, Pair<LocalDate, String>>> {
        val month = YearMonth.parse(roster.month)
        val days = (1..month.lengthOfMonth()).map { month.atDay(it) }
        val absences = repo.absences(roster.id) + repo.adjacentPublishedAbsences(roster.wardId, roster.month)
        return absences.flatMap { a -> days.filter { dateOverlaps(it, roster.zone, a.startsAt, a.endsAt) }.map { Triple(a.nurseId, it, a.kind) } }
            .groupBy { it.first to it.second }
            .map { (key, list) -> key.first to (key.second to (if (list.any { it.third == ApprovedAbsenceKind.APPROVED_LEAVE.name }) ApprovedAbsenceKind.APPROVED_LEAVE.name else list.first().third)) }
            .sortedWith(compareBy({ it.second.first }, { it.first.toString() }))
    }

    /** A17: every publication of the month, newest first. Any ward member; no draft and no content. */
    @Transactional(readOnly = true)
    fun publishedHistory(wardId: UUID, month: String, subject: String): PublishedRevisionHistory {
        parseMonth(month)
        requireMember(wardId, subject)
        val items = repo.publishedHistory(wardId, month).map { PublishedRevision(it.revision, it.publishedAt!!, it.active) }
        return PublishedRevisionHistory(wardId, month, items)
    }

    /**
     * A17: the active publication against the one right before it (decision 17), shift by shift. Only published
     * rosters are compared, and only assignments: no absence, rest day or draft. Ward-wide view permission.
     */
    @Transactional(readOnly = true)
    fun publishedWardChanges(wardId: UUID, month: String, subject: String): PublishedWardChanges {
        parseMonth(month)
        requireWardView(wardId, subject)
        val (current, previous) = publishedPair(wardId, month)
        val changes = previous?.let { shiftChanges(repo.slots(it.id), repo.slots(current.id)) }.orEmpty()
        return PublishedWardChanges(
            wardId, month, current.zone.id, current.revision, previous?.revision, changes.map { it.date }.distinct(), changes,
        )
    }

    /** A17: the signed-in nurse's own days that changed between the two latest publications. */
    @Transactional(readOnly = true)
    fun publishedMineChanges(wardId: UUID, month: String, subject: String): PublishedPersonalChanges {
        parseMonth(month)
        requireMember(wardId, subject)
        val nurseId = repo.findNurseIdBySubject(wardId, subject)
            ?: throw BusinessException(ErrorCode.NURSE_IDENTITY_REQUIRED)
        val (current, previous) = publishedPair(wardId, month)
        fun own(roster: DbRoster) = repo.slots(roster.id).filter { it.nurseId == nurseId }.groupBy { it.date }
        val changes = previous?.let { prev ->
            val before = own(prev)
            val after = own(current)
            (before.keys + after.keys).sorted().mapNotNull { date ->
                val old = before[date].orEmpty()
                val new = after[date].orEmpty()
                fun key(slots: List<DbSlot>) = slots.map(::assignmentKey).sorted()
                if (key(old) == key(new)) null
                else PersonalChange(date, old.map(::personal), new.map(::personal))
            }
        }.orEmpty()
        return PublishedPersonalChanges(wardId, month, current.zone.id, current.revision, previous?.revision, changes)
    }

    /**
     * A17: a revision draft against the published roster it was copied from: the shifts whose nurses differ, and the
     * draft's assignments that break a hard rule now (added leave, a deactivated nurse, a changed policy). Admin only.
     */
    @Transactional(readOnly = true)
    fun draftChanges(rosterId: UUID, subject: String): DraftChanges {
        val roster = visibleToAdmin(rosterId, subject)
        val base = roster.baseRosterId?.let(repo::findRoster)
            ?: if (roster.status == "DRAFT") repo.activePublished(roster.wardId, roster.month) else null
        val slots = repo.slots(roster.id)
        val changes = base?.let { shiftChanges(repo.slots(it.id), slots) }.orEmpty()
        val affected = if (roster.status == "DRAFT") {
            val context = loadValidationContext(roster, slots)
            val nurses = mutableMapOf<UUID, DbNurse?>()
            slots.filter { it.nurseId != null }.mapNotNull { slot ->
                val violations = candidateViolations(roster, slot, slot.nurseId!!, context, nurses)
                if (violations.isEmpty()) null
                else AffectedAssignment(slot.id, slot.date, slot.shiftTypeId, slot.shiftCode, slot.nurseId, slot.nurseName, violations)
            }
        } else emptyList()
        val nurses = (changes.flatMap { change ->
            // A nurse whose own entries differ: added, removed, or at other times.
            fun of(list: List<ShiftAssignee>, id: UUID) = list.filter { it.nurseId == id }.map { "${it.shiftCode}|${it.startsAt}|${it.endsAt}" }.sorted()
            (change.before + change.after).filter { of(change.before, it.nurseId) != of(change.after, it.nurseId) }
                .map { ChangeNurse(it.nurseId, it.displayName) }
        } + affected.map { ChangeNurse(it.nurseId, it.displayName) }).distinctBy { it.nurseId }.sortedBy { it.displayName ?: "" }
        val dates = (changes.map { it.date } + affected.map { it.date }).distinct().sorted()
        return DraftChanges(roster.id, roster.revision, base?.revision, dates, nurses, changes, affected)
    }

    /**
     * A published slot as a revision draft slot: code, kind and times are computed together from the shift type's
     * current settings, as [replaceRequirements] does. A type deactivated since keeps the published values, all
     * three, so a slot never mixes two settings.
     */
    private fun revisionSlot(slot: DbSlot, shift: ShiftDefinition?, zone: ZoneId): NewSlot {
        if (shift == null) {
            return NewSlot(slot.date, slot.shiftTypeId, slot.shiftCode, slot.kind, slot.startsAt, slot.endsAt,
                slot.requiredQualifications.toList(), slot.teamId, slot.seniorRequired)
        }
        val (start, end) = shiftInterval(slot.date, shift, zone)
        return NewSlot(slot.date, slot.shiftTypeId, shift.code, shift.kind, start, end,
            slot.requiredQualifications.toList(), slot.teamId, slot.seniorRequired)
    }

    /**
     * The instants a shift of [shift] on [date] covers in the ward's [zone]. A clock change can make the local times
     * empty or reversed (02:30–03:30 on a spring-forward day): refused as INVALID_SHIFT_INTERVAL, for new demand and
     * for a revision draft's copied slots alike.
     */
    private fun shiftInterval(date: LocalDate, shift: ShiftDefinition, zone: ZoneId): Pair<Instant, Instant> {
        val start = date.atTime(shift.start).atZone(zone).toInstant()
        val end = (if (shift.spansMidnight) date.plusDays(1) else date).atTime(shift.end).atZone(zone).toInstant()
        if (!start.isBefore(end)) throw BusinessException(ErrorCode.INVALID_SHIFT_INTERVAL)
        return start to end
    }

    /** The active publication and the one published right before it, if any. */
    private fun publishedPair(wardId: UUID, month: String): Pair<DbRoster, DbRoster?> {
        val history = repo.publishedHistory(wardId, month)
        val current = history.firstOrNull { it.active } ?: throw BusinessException(ErrorCode.PUBLISHED_ROSTER_NOT_FOUND)
        // The history is newest first by time, then revision: the next entry is the one published right before.
        return current to history.getOrNull(history.indexOf(current) + 1)
    }

    /**
     * Shifts (date and type) whose assignments differ between [before] and [after], counting repeats. An assignment
     * is the nurse with the code and times: the same nurse at other times (an edited shift type) is a change too.
     */
    private fun shiftChanges(before: List<DbSlot>, after: List<DbSlot>): List<ShiftChange> {
        fun group(slots: List<DbSlot>) = slots.filter { it.nurseId != null }.groupBy { it.date to it.shiftTypeId }
        val old = group(before)
        val new = group(after)
        return (old.keys + new.keys).sortedWith(compareBy({ it.first }, { it.second.toString() })).mapNotNull { key ->
            val was = old[key].orEmpty()
            val now = new[key].orEmpty()
            if (was.map(::assignmentKey).sorted() == now.map(::assignmentKey).sorted()) return@mapNotNull null
            fun nurses(slots: List<DbSlot>) = slots.map { ShiftAssignee(it.nurseId!!, it.nurseName, it.shiftCode, it.startsAt, it.endsAt) }.sortedBy { it.displayName ?: "" }
            ShiftChange(key.first, key.second, (now.firstOrNull() ?: was.first()).shiftCode, nurses(was), nurses(now))
        }
    }

    private fun personal(slot: DbSlot) = PersonalAssignment(slot.date, slot.shiftCode, slot.startsAt, slot.endsAt)

    private fun assignmentKey(slot: DbSlot) = "${slot.nurseId}|${slot.shiftCode}|${slot.startsAt}|${slot.endsAt}"

    // ── Internal helpers ──

    private fun blockingViolations(roster: DbRoster, slots: List<DbSlot>): List<RuleDiagnostic> {
        val context = loadValidationContext(roster, slots)
        val nursesById = mutableMapOf<UUID, DbNurse?>()
        return slots.filter { it.nurseId != null }.flatMap { slot ->
            candidateViolations(roster, slot, slot.nurseId!!, context, nursesById)
        }.plus(draftAbsenceConflicts(roster)).plus(draftRestConflicts(roster, context))
            .distinctBy { it.code to it.affectedDate }
    }

    private fun diagnose(roster: DbRoster, slots: List<DbSlot>, violations: List<RuleDiagnostic>, subject: String): ConfirmationCheck {
        fun unfilled(slot: DbSlot, reason: String) = UnfilledSlotDiagnostic(
            slot.id, slot.date, slot.shiftTypeId, slot.shiftCode, slot.teamId, reason, ConfirmationReasons.message(reason),
        )
        val empty = slots.filter { it.nurseId == null }
        // Only nurses the roster is made for: an inactive or excluded record is not short of anything here.
        val shortfalls = hourDiagnostics.diagnose(roster.id, subject).nurses
            .filter { it.nurse.rosterable && it.status == TargetStatus.SHORTFALL }
            .map {
                HourShortfallDiagnostic(
                    it.nurse.nurseId, it.nurse.displayName, it.targetMinutes, it.creditMinutes, -it.remainingMinutes,
                    ConfirmationReasons.BELOW_MONTHLY_TARGET, ConfirmationReasons.message(ConfirmationReasons.BELOW_MONTHLY_TARGET),
                )
            }
            .sortedWith(compareByDescending<HourShortfallDiagnostic> { it.shortfallMinutes }.thenBy { it.nurseId.toString() })
        return ConfirmationCheck(
            roster.id, roster.status, roster.revision, slots.isNotEmpty(), violations,
            empty.filter { !it.seniorRequired }.map { unfilled(it, ConfirmationReasons.UNFILLED_SLOT) },
            empty.filter { it.seniorRequired }.map { unfilled(it, ConfirmationReasons.SENIOR_UNFILLED) },
            shortfalls,
        )
    }

    /**
     * Each category must be acknowledged exactly as the server computes it now. A missing list where items exist
     * is "not acknowledged" (422); any other difference means the diagnosis changed after the admin looked (409).
     */
    private fun requireAcknowledged(check: ConfirmationCheck, ack: ConfirmAcknowledgements?) {
        val general = ack?.generalUnfilledSlotIds.orEmpty()
        val senior = ack?.seniorUnfilledSlotIds.orEmpty()
        val hours = ack?.hourShortfalls.orEmpty()
        if ((check.generalUnfilled.isNotEmpty() && general.isEmpty()) || (check.seniorUnfilled.isNotEmpty() && senior.isEmpty())) {
            throw BusinessException(ErrorCode.UNFILLED_ACK_REQUIRED)
        }
        if (check.hourShortfalls.isNotEmpty() && hours.isEmpty()) {
            throw BusinessException(ErrorCode.HOUR_SHORTFALL_ACK_REQUIRED)
        }
        val matches = general.size == check.generalUnfilled.size && general.toSet() == check.generalUnfilled.map { it.slotId }.toSet() &&
            senior.size == check.seniorUnfilled.size && senior.toSet() == check.seniorUnfilled.map { it.slotId }.toSet() &&
            hours.size == check.hourShortfalls.size &&
            hours.associate { it.nurseId to it.shortfallMinutes } == check.hourShortfalls.associate { it.nurseId to it.shortfallMinutes }
        if (!matches) throw BusinessException(ErrorCode.CONFIRM_ACK_MISMATCH)
    }

    /**
     * A manual placement: an OF automatic placement put on that day gives way to it, so the nurse is checked without
     * it and the caller removes it on assignment. An admin-entered OF/SOF blocks the day unless the request explicitly
     * replaces it with work; confirmed off requests and all other hard rules still apply.
     */
    private fun manualViolations(roster: DbRoster, slot: DbSlot, nurseId: UUID, clearRestDay: Boolean = false): Pair<List<RuleDiagnostic>, RosterRestDay?> {
        val autoOff = repo.restDays(roster.id).firstOrNull { it.nurseId == nurseId && it.date == slot.date && (clearRestDay || (it.kind == RestDayKind.OF && it.suggested)) }
            ?: return candidateViolations(roster, slot, nurseId) to null
        val context = loadValidationSource(roster, repo.slots(roster.id)).context(roster, setOf(autoOff))
        return candidateViolations(roster, slot, nurseId, context) to autoOff
    }

    private fun candidateViolations(
        roster: DbRoster,
        slot: DbSlot,
        nurseId: UUID,
        context: ValidationContext = loadValidationContext(roster),
        nursesById: MutableMap<UUID, DbNurse?> = mutableMapOf(),
    ): List<RuleDiagnostic> {
        val nurse = nursesById.getOrPut(nurseId) { repo.findNurse(nurseId, roster.wardId) }
            ?: throw BusinessException(ErrorCode.NURSE_NOT_FOUND)
        val extra = teamViolations(slot, nurse, context.crossTeam).toMutableList()
        if (!nurse.active) extra += RuleDiagnostic("NURSE_INACTIVE", "HARD", "활성화되지 않은 간호사입니다.", slot.date)
        if (!nurse.qualifications.containsAll(slot.requiredQualifications)) {
            extra += RuleDiagnostic("QUALIFICATION_MISSING", "HARD", "필수 자격이 부족합니다.", slot.date)
        }
        val candidate = ShiftAssignment(slot.id, nurseId, slot.date, slot.kind, slot.startsAt, slot.endsAt)
        return extra + validator.validate(
            candidate, context.assignments, context.absences, nurse.workPattern, context.consecutiveWork, context.confirmedOffs,
        ).map(RuleDiagnostic::from)
    }

    private fun teamViolations(slot: DbSlot, nurse: DbNurse, crossTeam: CrossTeamSupportRule): List<RuleDiagnostic> = buildList {
        crossTeam.validate(nurse.id, nurse.teamId, slot.teamId, slot.date, slot.shiftTypeId)
            ?.let { add(RuleDiagnostic.from(it)) }
        if (slot.seniorRequired && !nurse.seniorEligible) {
            add(RuleDiagnostic("SENIOR_REQUIRED", "HARD", "선임 자격이 필요한 근무 칸입니다.", slot.date))
        }
    }

    private fun loadValidationContext(
        roster: DbRoster,
        ownSlots: List<DbSlot> = repo.slots(roster.id),
    ): ValidationContext = loadValidationSource(roster, ownSlots).context(roster)

    /** Everything a [ValidationContext] reads from the database, so the rest-day dependent parts can be rebuilt cheaply. */
    private class ValidationSource(
        val existing: List<ShiftAssignment>,
        val absences: List<DbAbsence>,
        val ownAbsences: List<DbAbsence>,
        val covered: ClosedRange<LocalDate>,
        val rests: List<RosterRestDay>,
        val adjacentRests: List<RosterRestDay>,
        val maxConsecutiveWorkDays: Int,
        val confirmedOffDays: Set<Pair<UUID, LocalDate>>,
        val requestedOffs: Set<Pair<UUID, LocalDate>>,
        val crossTeam: CrossTeamSupportRule,
    )

    private fun loadValidationSource(roster: DbRoster, ownSlots: List<DbSlot>): ValidationSource {
        val publishedMonths = repo.adjacentPublishedMonths(roster.wardId, roster.month)
        val adjacentPublished = publishedMonths.flatMap { (_, id) -> repo.slots(id) }
        val existing = (ownSlots + adjacentPublished).mapNotNull { it.assignment() }
        val ownAbsences = repo.absences(roster.id)
        val adjacentAbsences = repo.adjacentPublishedAbsences(roster.wardId, roster.month)
        val month = YearMonth.parse(roster.month)
        val available = publishedMonths.map { it.first }.toSet()
        var first = month
        var last = month
        while (first.minusMonths(1) in available) first = first.minusMonths(1)
        while (last.plusMonths(1) in available) last = last.plusMonths(1)
        val covered = first.atDay(1)..last.atEndOfMonth()
        val policy = repo.maxConsecutiveWorkDays(roster.wardId) ?: throw BusinessException(ErrorCode.WARD_NOT_FOUND)
        val confirmedOffDays = repo.confirmedOffDays(roster.wardId, covered.start, covered.endInclusive)
        return ValidationSource(
            existing, ownAbsences + adjacentAbsences, ownAbsences, covered,
            repo.restDays(roster.id), repo.adjacentPublishedRestDays(roster.wardId, roster.month), policy,
            confirmedOffDays,
            repo.offRequestDays(roster.wardId, month, "SUBMITTED", onTimeOnly = true).toSet(),
            CrossTeamSupportRule(supportAllowances.activeOverlapping(roster.wardId, month.atDay(1), month.atEndOfMonth())),
        )
    }

    /**
     * Builds the context without database reads; [droppedRest] are suggested rest days this generation replaces. With
     * [openMonth] (automatic placement) a day of the draft month the nurse does not work counts as a possible OF for the
     * consecutive-work limit; the run then records the OF days it needs ([ConsecutiveWorkRule.offDaysNeeded]).
     */
    private fun ValidationSource.context(
        roster: DbRoster, droppedRest: Set<RosterRestDay> = emptySet(), openMonth: Boolean = false,
    ): ValidationContext {
        val approved = absences.map { ApprovedAbsence(it.nurseId, ApprovedAbsenceKind.valueOf(it.kind), it.startsAt, it.endsAt) }
        val rests = rests.filter { it !in droppedRest }
        val annualLeave = absences.filter { it.kind == ApprovedAbsenceKind.APPROVED_LEAVE.name }.groupBy { it.nurseId }
        val effectiveRests = (rests + adjacentRests + confirmedOffDays.map { (nurseId, date) ->
            RosterRestDay(nurseId, date, RestDayKind.OF)
        }).filter { rest ->
            rest.date in covered && annualLeave[rest.nurseId]?.none { rest.conflictsWith(it, roster.zone) } != false
        }
        val consecutiveWork = if (openMonth) {
            val month = YearMonth.parse(roster.month)
            val days = (1..month.lengthOfMonth()).map { month.atDay(it) }
            // Annual leave cannot hold an OF (REST_DAY_CONFLICT), so it never breaks a block.
            val noRest = annualLeave.mapValues { (_, leave) ->
                days.filter { day -> leave.any { dateOverlaps(day, roster.zone, it.startsAt, it.endsAt) } }.toSet()
            }
            ConsecutiveWorkRule(maxConsecutiveWorkDays, covered, effectiveRests, month.atDay(1)..month.atEndOfMonth(), noRest)
        } else {
            ConsecutiveWorkRule(maxConsecutiveWorkDays, covered, effectiveRests)
        }
        val restConflicts = restLeaveConflicts(rests, absences, roster.zone) + restLeaveConflicts(adjacentRests, ownAbsences, roster.zone)
        return ValidationContext(existing, approved, consecutiveWork, restConflicts, ConfirmedOffRequestRule(confirmedOffDays), requestedOffs, crossTeam)
    }

    /** True when the suggested [rest] overlaps approved annual leave: it can never stay, whatever else is kept. */
    private fun ValidationSource.leaveConflict(rest: RosterRestDay, roster: DbRoster): Boolean =
        absences.any { it.nurseId == rest.nurseId && it.kind == ApprovedAbsenceKind.APPROVED_LEAVE.name && rest.conflictsWith(it, roster.zone) }

    private fun validateAbsence(roster: DbRoster, input: ApprovedAbsenceInput) {
        if (input.kind !in setOf("APPROVED_LEAVE", "APPROVED_HALF_DAY") || !input.startsAt.isBefore(input.endsAt)) {
            throw BusinessException(ErrorCode.INVALID_ABSENCE)
        }
        val month = parseMonth(roster.month)
        val monthStart = month.atDay(1).atStartOfDay(roster.zone).toInstant()
        val nextMonthStart = month.plusMonths(1).atDay(1).atStartOfDay(roster.zone).toInstant()
        if (!(input.startsAt < nextMonthStart && monthStart < input.endsAt)) {
            throw BusinessException(ErrorCode.ABSENCE_OUTSIDE_ROSTER)
        }
        if (repo.findNurse(input.nurseId, roster.wardId) == null) {
            throw BusinessException(ErrorCode.NURSE_NOT_FOUND)
        }
        if (input.kind == ApprovedAbsenceKind.APPROVED_LEAVE.name &&
            (repo.restDays(roster.id) + repo.adjacentPublishedRestDays(roster.wardId, roster.month)).any {
                it.nurseId == input.nurseId && dateOverlaps(it.date, roster.zone, input.startsAt, input.endsAt)
            }) throw BusinessException(ErrorCode.REST_DAY_CONFLICT)
        val adjacentPublished = repo.adjacentPublishedRosterIds(roster.wardId, roster.month).flatMap { repo.slots(it) }
        // A17: in a revision draft, leave approved after publication may overlap a copied assignment. That assignment
        // then breaks APPROVED_LEAVE_OVERLAP, shows among the draft's affected assignments and blocks confirmation
        // until it is moved. Other months' published shifts cannot be edited here, so those still refuse.
        val own = if (roster.baseRosterId != null) emptyList() else repo.slots(roster.id)
        val conflict = (own + adjacentPublished).any { slot ->
            slot.nurseId == input.nurseId && input.startsAt < slot.endsAt && slot.startsAt < input.endsAt
        }
        if (conflict) {
            throw BusinessException(ErrorCode.ABSENCE_ASSIGNMENT_OVERLAP)
        }
    }

    private fun draftAbsenceConflicts(roster: DbRoster): List<RuleDiagnostic> {
        val adjacentPublished = repo.adjacentPublishedRosterIds(roster.wardId, roster.month).flatMap { repo.slots(it) }
        return repo.absences(roster.id).flatMap { absence ->
            adjacentPublished.filter { slot ->
                slot.nurseId == absence.nurseId && absence.startsAt < slot.endsAt && slot.startsAt < absence.endsAt
            }.map { slot ->
                RuleDiagnostic(
                    "APPROVED_ABSENCE_PUBLISHED_OVERLAP", "HARD",
                    "승인된 부재 시간과 다른 월의 공개 근무가 겹칩니다.", slot.date,
                )
            }
        }
    }

    private fun dateOverlaps(date: LocalDate, zone: ZoneId, start: Instant, end: Instant): Boolean =
        start < date.plusDays(1).atStartOfDay(zone).toInstant() && date.atStartOfDay(zone).toInstant() < end

    private fun RosterRestDay.conflictsWith(absence: DbAbsence, zone: ZoneId): Boolean =
        dateOverlaps(date, zone, absence.startsAt, absence.endsAt)

    private fun restLeaveConflicts(
        restDays: List<RosterRestDay>, absences: List<DbAbsence>, zone: ZoneId,
    ): List<RuleDiagnostic> {
        val leave = absences.filter { it.kind == ApprovedAbsenceKind.APPROVED_LEAVE.name }.groupBy { it.nurseId }
        return restDays.filter { rest -> leave[rest.nurseId]?.any { rest.conflictsWith(it, zone) } == true }
            .map { RuleDiagnostic("REST_DAY_CONFLICT", "HARD", "휴식일과 승인 연차가 겹칩니다.", it.date) }
    }

    private fun draftRestConflicts(roster: DbRoster, context: ValidationContext): List<RuleDiagnostic> {
        val month = YearMonth.parse(roster.month)
        val bridge = context.consecutiveWork.bridgedViolation(month.atDay(1)..month.atEndOfMonth(), context.assignments)
        return context.restConflicts + listOfNotNull(bridge?.let(RuleDiagnostic::from))
    }

    /**
     * Soft-goal facts for automatic placement (A19b): monthly target and starting credit, Night-dedicated nurses,
     * whether an SOF will be suggested, the career tier from the team's manual order, and each slot's credit and
     * weekend flag. They only order candidates; hard rules stay with [PlacementCheck].
     */
    private inner class SoftGoals(
        val roster: DbRoster, nurseList: List<DbNurse>, calendar: MonthTarget, dropped: Set<Pair<UUID, LocalDate>>,
    ) {
        val month: YearMonth = YearMonth.parse(roster.month)
        val hours = hourDiagnostics.generationBaseline(roster, calendar, dropped)
        val nightPolicy: NightPolicy = nightPolicies.policyOf(roster.wardId)
        val dedicated: Set<UUID> = nightTerms.list(roster.wardId)
            .filter { it.status != NightDedicatedTermStatus.CANCELLED && it.covers(month) }.map { it.nurseId }.toSet() +
            nurseList.filter { it.workPattern == WorkPattern.NIGHT_ONLY }.map { it.id }
        private val keptSof = repo.restDays(roster.id).filter { it.kind == RestDayKind.SOF && (it.nurseId to it.date) !in dropped }

        /** Admin-entered SOF days per nurse: a nurse with any gets no suggestion (decision 16). */
        val adminSof: Map<UUID, Int> = keptSof.filter { !it.suggested }.groupingBy { it.nurseId }.eachCount()

        /** Suggested SOF days this run keeps because what stays needs them; they count toward the policy's days. */
        val keptSuggestedSof: Map<UUID, Int> = keptSof.filter { it.suggested }.groupingBy { it.nurseId }.eachCount()

        /** SOF days still to suggest for a nurse who reaches the SOF Nights. */
        fun sofToSuggest(nurseId: UUID): Int = maxOf(0, nightPolicy.sofDays - (keptSuggestedSof[nurseId] ?: 0))
        // Declared before [nurses], whose initializer reads them through sofCreditDates.
        private val absences = (repo.absences(roster.id) + repo.adjacentPublishedAbsences(roster.wardId, roster.month)).groupBy { it.nurseId }
        private val restDates = repo.restDays(roster.id).filter { (it.nurseId to it.date) !in dropped }.groupBy({ it.nurseId }, { it.date })
        private val confirmedOffs = repo.offRequestDays(roster.wardId, month, "CONFIRMED").toSet()

        val upperCareer: Map<UUID, Boolean> = careerTiers(roster.wardId)
        val nurses: List<EngineNurse> = nurseList.map { n ->
            val base = hours.nurses[n.id]
            val needsSuggestion = n.id !in dedicated && sofToSuggest(n.id) > 0 && (adminSof[n.id] ?: 0) == 0
            EngineNurse(
                n.id, n.teamId,
                upperCareer = upperCareer[n.id],
                targetMinutes = base?.targetMinutes,
                initialCreditMinutes = base?.creditMinutes ?: 0,
                nightCreditMinutes = if (n.workPattern == WorkPattern.NIGHT_ONLY) hours.policy.nightDedicatedNightCreditMinutes else null,
                dedicatedNight = n.id in dedicated,
                sofNightThreshold = if (needsSuggestion) nightPolicy.sofNightThreshold else null,
                anticipatedSofMinutes = if (needsSuggestion) hours.policy.sofCreditMinutes else 0,
                sofDays = sofToSuggest(n.id),
                sofCreditDates = if (needsSuggestion) sofCreditDates(n.id) else null,
            )
        }

        /**
         * Dates an SOF would earn credit on under A13 (target days without leave, half-day, a kept rest day or a
         * confirmed off request) and [suggestSof] could pick. Shifts are left to the engine, which tracks them.
         */
        private fun sofCreditDates(nurseId: UUID): Set<LocalDate> = (1..month.lengthOfMonth()).map { month.atDay(it) }.filter { day ->
            day !in hours.target.restDates && day !in restDates[nurseId].orEmpty() && (nurseId to day) !in confirmedOffs &&
                absences[nurseId].orEmpty().none { dateOverlaps(day, roster.zone, it.startsAt, it.endsAt) }
        }.toSet()

        fun slot(slot: DbSlot): EngineSlot {
            // Decision 14: a shift whose hours count toward the next month adds nothing to this month's target. That
            // is kept apart from a zero credit, since a dedicated nurse's Night credit replaces the type's own.
            val shift = hours.slots[slot.id]
            return EngineSlot(
                slot.id, slot.date, slot.kind, slot.startsAt, slot.endsAt, slot.teamId, slot.seniorRequired,
                slot.shiftTypeId, shift?.creditMinutes ?: 0,
                shift?.let { TargetHourCalculator.attributedMonth(it, roster.zone) == month } ?: true,
                slot.date in hours.target.restDates,
            )
        }
    }

    private fun softGoals(roster: DbRoster, nurses: List<DbNurse>, calendar: MonthTarget, dropped: Set<Pair<UUID, LocalDate>>) =
        SoftGoals(roster, nurses, calendar, dropped)

    /**
     * True for the upper half of each team by the admin's manual order, false for the lower half (decision 12: the
     * order wins over the hospital start month, which only ranks members the admin has not ordered).
     */
    private fun careerTiers(wardId: UUID): Map<UUID, Boolean> = repo.careerOrder(wardId).filter { it.teamId != null }
        .groupBy { it.teamId!! }.values.flatMap { members ->
            val ordered = members.sortedWith(
                compareBy<com.nurseflow.roster.persistence.repository.NurseCareer, Int?>(nullsLast()) { it.teamOrder }
                    .thenBy(nullsLast()) { it.careerStartedOn }
                    .thenBy { it.nurseId.toString() },
            )
            val upper = (ordered.size + 1) / 2
            ordered.mapIndexed { index, it -> it.nurseId to (index < upper) }
        }.toMap()

    /**
     * SOF days for general nurses whose Nights this month reached the ward threshold and who have no admin-entered
     * SOF (A19b, decision 16). A day is free when the nurse works no slot, has no rest day, approved leave or
     * half-day, and no confirmed off request on it. Target days come first (an SOF there credits time), then a day
     * right after a Night, then the earliest.
     */
    private fun suggestSof(roster: DbRoster, slots: List<DbSlot>, soft: SoftGoals): Pair<List<RosterRestDay>, List<RuleDiagnostic>> {
        val policy = soft.nightPolicy
        if (policy.sofDays == 0) return emptyList<RosterRestDay>() to emptyList()
        val month = soft.month
        val byNurse = slots.filter { it.nurseId != null }.groupBy { it.nurseId!! }
        val rests = repo.restDays(roster.id).groupBy { it.nurseId }
        val absences = (repo.absences(roster.id) + repo.adjacentPublishedAbsences(roster.wardId, roster.month)).groupBy { it.nurseId }
        val confirmed = repo.offRequestDays(roster.wardId, month, "CONFIRMED").toSet()
        val days = (1..month.lengthOfMonth()).map { month.atDay(it) }
        val suggestions = mutableListOf<RosterRestDay>()
        val failed = mutableListOf<UUID>()
        for (nurse in soft.nurses.filter { it.sofNightThreshold != null }.sortedBy { it.id.toString() }) {
            val own = byNurse[nurse.id].orEmpty()
            val nightShifts = own.filter { it.kind == ShiftKind.NIGHT && YearMonth.from(it.date) == month }
            // Counted per assignment, like the Night diagnosis: two Nights on one date are two. Dates only pick the day.
            if (nightShifts.size < nurse.sofNightThreshold!!) continue
            val nightDates = nightShifts.map { it.date }.toSet()
            val worked = own.map { it.date }.toSet()
            val rested = rests[nurse.id].orEmpty().map { it.date }.toSet()
            val free = days.filter { day ->
                day !in worked && day !in rested && (nurse.id to day) !in confirmed &&
                    absences[nurse.id].orEmpty().none { dateOverlaps(day, roster.zone, it.startsAt, it.endsAt) }
            }
            val need = soft.sofToSuggest(nurse.id)
            val picked = free.sortedWith(compareBy({ it in soft.hours.target.restDates }, { it.minusDays(1) !in nightDates }, { it }))
                .take(need)
            if (picked.size < need) failed += nurse.id
            picked.forEach { suggestions += RosterRestDay(nurse.id, it, RestDayKind.SOF, suggested = true) }
        }
        val diagnostics = suggestions.groupingBy { it.date }.eachCount().toSortedMap().map { (date, count) ->
            RuleDiagnostic("SOF_SUGGESTED", "SOFT", "Night 근무가 많은 간호사 ${count}명에게 이날 SOF 휴무를 넣었습니다. 확정 전에 확인해 주세요.", date)
        } + if (failed.isEmpty()) emptyList() else listOf(
            RuleDiagnostic("SOF_NOT_SUGGESTED", "SOFT", "빈 날이 없어 간호사 ${failed.size}명에게 SOF 휴무를 넣지 못했습니다. 직접 넣어 주세요."),
        )
        return suggestions to diagnostics
    }

    /**
     * The OF days the placement relied on: placement let a day of the month the nurse does not work end a run of work,
     * so each block of work longer than the limit gets an OF on its latest such day. Recorded after the SOF days,
     * which already break blocks, and marked suggested so the next run replaces them.
     */
    private fun suggestOff(roster: DbRoster, slots: List<DbSlot>, soft: SoftGoals): Pair<List<RosterRestDay>, List<RuleDiagnostic>> {
        val context = loadValidationSource(roster, slots).context(roster, openMonth = true)
        val offs = soft.nurses.sortedBy { it.id.toString() }.flatMap { nurse ->
            context.consecutiveWork.offDaysNeeded(nurse.id, context.assignments).map { RosterRestDay(nurse.id, it, RestDayKind.OF, suggested = true) }
        }
        val diagnostics = if (offs.isEmpty()) emptyList() else listOf(
            RuleDiagnostic("OF_SUGGESTED", "SOFT",
                "연속 근무 ${repo.maxConsecutiveWorkDays(roster.wardId)}일 제한을 지키도록 간호사 ${offs.map { it.nurseId }.distinct().size}명에게 OF ${offs.size}일을 넣었습니다."),
        )
        return offs to diagnostics
    }

    /**
     * Every other day of the month a rosterable nurse has no shift starting, no rest day and no annual leave becomes an
     * OF, so the roster states each nurse's day (D, E, N, OF, SOF) instead of leaving it blank. They are marked
     * suggested: the next run replaces them, and a manual assignment on that day removes it.
     */
    private fun fillOff(roster: DbRoster, slots: List<DbSlot>, nurseIds: List<UUID>): List<RosterRestDay> {
        val month = YearMonth.parse(roster.month)
        val days = (1..month.lengthOfMonth()).map { month.atDay(it) }
        val working = slots.filter { it.nurseId != null }.map { it.nurseId!! to it.date }.toSet()
        val resting = repo.restDays(roster.id).map { it.nurseId to it.date }.toSet()
        // Annual leave here or in a published neighbouring month running into this one cannot hold an OF.
        val leave = (repo.absences(roster.id) + repo.adjacentPublishedAbsences(roster.wardId, roster.month))
            .filter { it.kind == ApprovedAbsenceKind.APPROVED_LEAVE.name }.groupBy { it.nurseId }
        return nurseIds.distinct().sortedBy { it.toString() }.flatMap { nurse ->
            days.filter { day ->
                (nurse to day) !in working && (nurse to day) !in resting &&
                    leave[nurse]?.none { dateOverlaps(day, roster.zone, it.startsAt, it.endsAt) } != false
            }.map { RosterRestDay(nurse, it, RestDayKind.OF, suggested = true) }
        }
    }

    /**
     * Shift groups (one shift type, date and team) of two or more nurses drawn only from the lower half of the team's
     * manual order (A19b): the career mix the admin may want to look at. Soft only.
     */
    private fun careerMixDiagnostics(slots: List<DbSlot>, soft: SoftGoals): List<RuleDiagnostic> =
        slots.filter { it.nurseId != null && it.teamId != null }
            .groupBy { Triple(it.date, it.shiftTypeId, it.teamId) }
            .filter { (_, group) ->
                val tiers = group.map { soft.upperCareer[it.nurseId] }
                group.size >= 2 && tiers.all { it == false }
            }
            .keys.groupingBy { it.first }.eachCount().toSortedMap()
            .map { (date, count) ->
                RuleDiagnostic("CAREER_MIX_UNMET", "SOFT", "팀 순서 아래쪽 간호사끼리만 일하는 근무가 ${count}개 있습니다.", date)
            }

    /** Night-dedicated nurses left below the ward's monthly minimum Nights (A15 value, A19b placement). Soft only. */
    private fun dedicatedNightDiagnostics(slots: List<DbSlot>, soft: SoftGoals): List<RuleDiagnostic> {
        val nights = slots.filter { it.nurseId != null && it.kind == ShiftKind.NIGHT && YearMonth.from(it.date) == soft.month }
            .groupingBy { it.nurseId!! }.eachCount()
        val short = soft.nurses.filter { it.dedicatedNight }.count { (nights[it.id] ?: 0) < soft.nightPolicy.dedicatedMinNights }
        return if (short == 0) emptyList() else listOf(
            RuleDiagnostic(
                "DEDICATED_NIGHT_SHORTFALL", "SOFT",
                "Night 전담 간호사 ${short}명이 한 달 최소 Night ${soft.nightPolicy.dedicatedMinNights}회를 채우지 못했습니다.",
            ),
        )
    }

    /**
     * One SOFT diagnostic per date where generation itself assigned nurses against their submitted off requests
     * (preference, A12), with how many. Preserved locked assignments were the admin's choice, not generation's.
     */
    private fun unmetOffRequests(selected: Map<UUID, UUID>, slots: List<DbSlot>, context: ValidationContext): List<RuleDiagnostic> {
        val dates = slots.associate { it.id to it.date }
        return selected.mapNotNull { (slotId, nurseId) -> dates[slotId]?.let { nurseId to it } }
            .filter { it in context.requestedOffs }.distinct()
            .groupingBy { it.second }.eachCount().toSortedMap()
            .map { (date, count) ->
                RuleDiagnostic("OFF_REQUEST_NOT_HONORED", "SOFT", "필요 인원과 필수 규칙 때문에 희망 오프 ${count}건을 반영하지 못했습니다.", date)
            }
    }

    private fun view(roster: DbRoster): RosterView {
        val all = repo.slots(roster.id)
        return RosterView(
            roster.id, roster.wardId, roster.month, roster.status, roster.revision, roster.zone.id,
            staffing(all),
            all.map {
                SlotView(
                    it.id, it.date, it.shiftTypeId, it.shiftCode, it.kind.name, it.startsAt, it.endsAt,
                    if (it.nurseId == null) "UNFILLED" else "FILLED",
                    it.nurseId?.let { nurseId -> AssignmentView(nurseId, it.nurseName ?: "", it.locked) },
                    it.teamId, it.seniorRequired,
                )
            },
            roster.publishedAt,
            roster.needsRevalidation && roster.status == "DRAFT",
        )
    }

    private fun staffing(slots: List<DbSlot>): StaffingSummary = StaffingSummary(
        required = slots.size,
        assigned = slots.count { it.nurseId != null },
        unfilled = slots.count { it.nurseId == null },
        seniorUnfilled = slots.count { it.seniorRequired && it.nurseId == null },
    )

    private fun summary(roster: DbRoster): RosterSummary {
        val all = repo.slots(roster.id)
        return RosterSummary(
            roster.id, roster.wardId, roster.month, roster.status, roster.revision, roster.zone.id,
            staffing(all),
            roster.publishedAt,
            roster.needsRevalidation && roster.status == "DRAFT",
        )
    }

    private fun visibleToAdmin(id: UUID, subject: String): DbRoster {
        val roster = repo.findRoster(id)
            ?: throw BusinessException(ErrorCode.ROSTER_NOT_FOUND)
        requireAdmin(roster.wardId, subject)
        return roster
    }

    private fun lockAuthorizedRoster(id: UUID, subject: String): DbRoster {
        val roster = visibleToAdmin(id, subject)
        if (!repo.lockWard(roster.wardId)) throw BusinessException(ErrorCode.WARD_NOT_FOUND)
        // A membership change committed while this request waited must not let a revoked admin finish.
        requireAdmin(roster.wardId, subject)
        repo.lockRoster(id)
        return repo.findRoster(id)!!
    }

    private fun lockedDraft(id: UUID, ifMatch: String, subject: String): DbRoster =
        lockAuthorizedRoster(id, subject).also {
            checkRevision(it, ifMatch)
            ensureDraft(it)
        }

    private fun ensureDraft(roster: DbRoster) {
        if (roster.status != "DRAFT") throw BusinessException(ErrorCode.NOT_DRAFT)
    }

    private fun absenceView(absence: DbAbsence) = ApprovedAbsenceView(
        absence.id, absence.nurseId, absence.kind, absence.startsAt, absence.endsAt,
    )

    /**
     * SHA-256 of what generation reads besides the draft and the ward policy: each rosterable nurse's active state,
     * team, senior flag, qualifications and work pattern, the confirmed off requests and the on-time submitted ones
     * (the same queries [loadValidationContext] uses), the month's cross-team support allowances and the neighbouring
     * published rosters. The parts are serialized as JSON arrays, so list boundaries survive (["A","B"] and ["A, B"]
     * differ), and every list is sorted, so the same input gives the same hash.
     */
    private fun generationInputHash(roster: DbRoster, calendarTarget: MonthTarget = hourDiagnostics.monthTarget(roster)): String {
        val month = YearMonth.parse(roster.month)
        val nurses = repo.activeNurses(roster.wardId).sortedBy { it.id.toString() }.map {
            listOf(it.id.toString(), it.active, it.teamId?.toString(), it.seniorEligible, it.qualifications.sorted(), it.workPattern.toString())
        }
        val confirmedOffs = repo.offRequestDays(roster.wardId, month, "CONFIRMED").map { listOf(it.first.toString(), it.second.toString()) }
            .sortedBy { it.joinToString("|") }
        val submittedOffs = repo.offRequestDays(roster.wardId, month, "SUBMITTED", onTimeOnly = true).map { listOf(it.first.toString(), it.second.toString()) }
            .sortedBy { it.joinToString("|") }
        val allowances = supportAllowances.activeOverlapping(roster.wardId, month.atDay(1), month.atEndOfMonth())
            .sortedBy { it.id.toString() }
            .map { listOf(it.id.toString(), it.nurseId.toString(), it.teamId.toString(), it.startDate.toString(), it.endDate.toString(), it.shiftTypeIds.map(Any::toString).sorted()) }
        val published = repo.adjacentPublishedMonths(roster.wardId, roster.month).map { listOf(it.first.toString(), it.second.toString()) }
            .sortedBy { it.joinToString("|") }
        // A19b soft goals: team order and career start (career tiers), dedicated terms, and the target calendar,
        // whose imported public holidays change without a ward policy revision.
        val careers = repo.careerOrder(roster.wardId).sortedBy { it.nurseId.toString() }
            .map { listOf(it.nurseId.toString(), it.teamOrder, it.careerStartedOn) }
        val terms = nightTerms.list(roster.wardId).filter { it.status != NightDedicatedTermStatus.CANCELLED && it.covers(month) }
            .sortedBy { it.id.toString() }.map { listOf(it.id.toString(), it.nurseId.toString(), it.startMonth.toString(), it.endMonth.toString()) }
        val calendar = calendarTarget.restDates.sorted().map { it.toString() }
        val json = mapper.writeValueAsString(listOf(nurses, confirmedOffs, submittedOffs, allowances, published, careers, terms, calendar))
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(json.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun readGenerationJob(jobId: UUID): GenerationJob? = repo.readGenerationJob(jobId)?.let(::generationJobView)

    private fun generationJobView(job: DbGenerationJob) = GenerationJob(
        jobId = job.jobId,
        rosterId = job.rosterId,
        status = job.status,
        sourceRosterRevision = job.sourceRevision,
        createdAt = job.createdAt,
        progressPercent = when (job.status) {
            "QUEUED" -> 0
            "RUNNING" -> null
            else -> 100
        },
        resultRosterRevision = job.resultRevision,
        staffing = job.staffingJson?.let { mapper.readValue(it, StaffingSummary::class.java) },
        diagnostics = job.diagnosticsJson?.let { mapper.readValue(it, diagnosticList) } ?: emptyList(),
        finishedAt = job.finishedAt,
        sourcePolicyRevision = job.sourcePolicyRevision,
        engine = job.engine,
        unfilledSlots = job.unfilledJson?.let { mapper.readValue(it, unfilledList) } ?: emptyList(),
    )

    /**
     * Every final decision of a generation is taken under the job row lock: a cancel either commits before it
     * (and wins) or waits until this transaction ends and then finds the job finished. Without the lock a cancel
     * landing after the last unlocked check was answered RUNNING while the job still ended another way.
     */
    private fun cancelRequestedUnderJobLock(jobId: UUID): Boolean {
        repo.lockGenerationJob(jobId)
        return repo.generationCancelled(jobId)
    }

    /** Ends a run that stopped before it placed anything; nothing in the draft has changed. */
    private fun finishStoppedBeforePlacement(jobId: UUID, stop: EngineStop) =
        if (stop == EngineStop.CANCELLED || cancelRequestedUnderJobLock(jobId)) {
            finishGeneration(jobId, "CANCELLED", null, null, emptyList())
        } else {
            finishGeneration(
                jobId, "TIMED_OUT", null, null,
                listOf(RuleDiagnostic("TIME_LIMIT_REACHED", "SOFT", "제한 시간 안에 배치를 시작하지 못해 근무표를 바꾸지 않았습니다.")),
            )
        }

    private fun finishFailedUnlessCancelled(jobId: UUID, diagnostics: List<RuleDiagnostic>) =
        if (cancelRequestedUnderJobLock(jobId)) {
            finishGeneration(jobId, "CANCELLED", null, null, emptyList())
        } else {
            finishGeneration(jobId, "FAILED", null, null, diagnostics)
        }

    private fun finishGeneration(
        jobId: UUID, status: String, resultRevision: Int?,
        staffing: StaffingSummary?, diagnostics: List<RuleDiagnostic>,
        engine: String? = null, unfilled: List<GenerationUnfilledSlot> = emptyList(),
    ) = repo.finishGeneration(
        jobId, status, resultRevision,
        staffing?.let(mapper::writeValueAsString), mapper.writeValueAsString(diagnostics),
        engine, mapper.writeValueAsString(unfilled),
    )

    private fun <T> replay(key: UUID, action: String, payload: Any, type: Class<T>): T? =
        when (val result = replays.replay(key, action, replays.requestHash(payload), type)) {
            ReplayLookup.Missing -> null
            ReplayLookup.Conflict -> throw BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED)
            is ReplayLookup.Found -> result.value
        }

    /**
     * Roster responses saved before slots carried their code and kind (A8) lack both fields; a retry of such a
     * request reads them from the slot's stored values, or from its type once the slot is gone.
     */
    private fun replayView(key: UUID, action: String, payload: Any): RosterView? {
        val saved = replay(key, action, payload, JsonNode::class.java) ?: return null
        val slots = saved.get("slots")
        for (i in 0 until (slots?.size() ?: 0)) {
            val slot = slots.get(i) as ObjectNode
            if (slot.has("shiftCode") && slot.has("shiftKind")) continue
            val (code, kind) = repo.slotShift(
                UUID.fromString(slot.get("slotId").asString()), UUID.fromString(slot.get("shiftTypeId").asString()),
            ) ?: continue
            slot.put("shiftCode", code)
            slot.put("shiftKind", kind)
        }
        return mapper.treeToValue(saved, RosterView::class.java)
    }

    /** Every caller holds the ward or roster lock, so a concurrent same key is another roster's or job's request. */
    private fun recordReplay(key: UUID, action: String, payload: Any, response: Any) = try {
        replays.recordReplay(key, action, replays.requestHash(payload), response)
    } catch (_: IdempotencyKeyRaceException) {
        throw BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED)
    }

    private fun checkRevision(roster: DbRoster, ifMatch: String) {
        if (ifMatch != "\"${etag(roster.id, roster.revision)}\"") {
            throw BusinessException(ErrorCode.STALE_ROSTER_REVISION, currentRevision = roster.revision)
        }
    }

    private fun requireAdmin(wardId: UUID, subject: String) {
        val roles = repo.memberships(wardId, subject)
        if (roles.isEmpty()) throw BusinessException(ErrorCode.WARD_NOT_FOUND)
        if ("WARD_ADMIN" !in roles) throw BusinessException(ErrorCode.WARD_ADMIN_REQUIRED)
    }

    private fun requireMember(wardId: UUID, subject: String) {
        if (repo.memberships(wardId, subject).isEmpty()) {
            throw BusinessException(ErrorCode.WARD_NOT_FOUND)
        }
    }

    private fun requireWardView(wardId: UUID, subject: String) {
        requireMember(wardId, subject)
        if (!repo.canViewWardCalendar(wardId, subject)) {
            throw BusinessException(ErrorCode.WARD_CALENDAR_VIEW_REQUIRED)
        }
    }

    private fun parseMonth(value: String): YearMonth = try {
        if (!Regex("^\\d{4}-(0[1-9]|1[0-2])$").matches(value)) throw IllegalArgumentException()
        YearMonth.parse(value)
    } catch (_: Exception) {
        throw BusinessException(ErrorCode.INVALID_MONTH)
    }


    private data class ValidationContext(
        val assignments: List<ShiftAssignment>,
        val absences: List<ApprovedAbsence>,
        val consecutiveWork: ConsecutiveWorkRule,
        val restConflicts: List<RuleDiagnostic>,
        val confirmedOffs: ConfirmedOffRequestRule,
        /** Submitted, not yet decided requests: preferences that generation tries to keep free (A12). */
        val requestedOffs: Set<Pair<UUID, LocalDate>>,
        val crossTeam: CrossTeamSupportRule,
    )
}
