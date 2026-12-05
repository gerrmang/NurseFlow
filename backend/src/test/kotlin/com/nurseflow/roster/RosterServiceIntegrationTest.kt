package com.nurseflow.roster

import com.nurseflow.common.error.BusinessException
import com.nurseflow.roster.application.model.*
import com.nurseflow.roster.application.generation.GenerationCoordinator
import com.nurseflow.roster.application.service.RosterService
import com.nurseflow.roster.application.service.RosterEligibilityService
import com.nurseflow.offrequest.application.service.OffRequestService
import com.nurseflow.policy.application.model.ShiftTypeCommand
import com.nurseflow.policy.application.service.ShiftTypeService
import com.nurseflow.policy.application.service.TargetHourPolicyService
import com.nurseflow.roster.domain.model.ShiftKind
import com.nurseflow.roster.domain.model.RestDayKind
import com.nurseflow.roster.domain.model.RosterRestDay
import com.nurseflow.staff.application.model.StaffInputCommand
import com.nurseflow.staff.application.service.StaffService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:h2:mem:roster_integration;DB_CLOSE_DELAY=-1",
])
class RosterServiceIntegrationTest @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val service: RosterService,
    private val generation: GenerationCoordinator,
    private val shiftTypes: ShiftTypeService,
    private val eligibility: RosterEligibilityService,
    private val staff: StaffService,
    private val offRequests: OffRequestService,
) {
    private lateinit var wardId: UUID
    private lateinit var nurseId: UUID
    private lateinit var dayTypeId: UUID
    private lateinit var nightTypeId: UUID
    private val admin = "test-admin"

    /** Real calendar reads; one test adds a public holiday right after the run's first read. */
    @MockitoSpyBean
    private lateinit var targetPolicies: TargetHourPolicyService

    @Test
    fun `staff the admin registered without an account are validated, generated and confirmed`() {
        val registered = UUID.randomUUID()
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,display_name,qualifications,active) VALUES(?,?,?,'[]',TRUE)",
            registered, wardId, "가상 미가입 간호사")
        assertEquals("ELIGIBLE", eligibility.get(wardId, admin).items.single { it.nurseId == registered }.reason)

        // Manual placement accepts the record that has no linked account.
        val manual = newRoster("2026-10", LocalDate.parse("2026-10-05"), dayTypeId)
        val slot = manual.slots.single().slotId
        assertTrue(service.validate(manual.rosterId, tag(manual), ValidateAssignmentRequest(slot, registered), admin).allowed)
        val assigned = assign(manual, registered)
        service.confirm(assigned.rosterId, tag(assigned), UUID.randomUUID(), acknowledgeAll(assigned.rosterId), admin)
        assertEquals("PUBLISHED", service.getRoster(assigned.rosterId, admin).status)

        // Automatic placement uses it too: with the linked nurse inactive, it is the only one who can fill the slot.
        jdbc.update("UPDATE nurses SET active=FALSE WHERE nurse_id=?", nurseId)
        val november = newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId)
        val automatic = waitForGeneration(generation.start(
            november.rosterId, tag(november), UUID.randomUUID(), StartGenerationRequest(false), admin,
        ))
        assertEquals("COMPLETED", automatic.status, automatic.diagnostics.toString())
        val generated = service.getRoster(november.rosterId, admin)
        assertEquals(registered, generated.slots.single().assignment?.nurseId)
        service.confirm(generated.rosterId, tag(generated), UUID.randomUUID(), acknowledgeAll(generated.rosterId), admin)
        assertEquals("PUBLISHED", service.getRoster(generated.rosterId, admin).status)
    }

    @Test
    fun `deactivating a registered record leaves it out of placement but keeps the published roster`() {
        val registered = UUID.randomUUID()
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,display_name,qualifications,active) VALUES(?,?,?,'[]',TRUE)",
            registered, wardId, "가상 미가입 간호사")
        val october = assign(newRoster("2026-10", LocalDate.parse("2026-10-30"), dayTypeId), registered)
        service.confirm(october.rosterId, tag(october), UUID.randomUUID(), acknowledgeAll(october.rosterId), admin)
        val publishedBefore = service.publishedWard(wardId, "2026-10", admin)
        val november = assign(newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId), registered)

        staff.updateStaff(wardId, registered, StaffInputCommand("가상 미가입 간호사", emptyList(), false, null), admin)

        assertEquals("STAFF_INACTIVE", eligibility.get(wardId, admin).items.single { it.nurseId == registered }.reason)
        val current = service.getRoster(november.rosterId, admin)
        val slot = current.slots.single().slotId
        val candidate = service.validate(current.rosterId, tag(current), ValidateAssignmentRequest(slot, registered), admin)
        assertFalse(candidate.allowed)
        assertTrue(candidate.hardViolations.any { it.code == "NURSE_INACTIVE" })
        val rejected = assertThrows(BusinessException::class.java) {
            service.confirm(current.rosterId, tag(current), UUID.randomUUID(), acknowledgeAll(current.rosterId), admin)
        }
        assertEquals("RULE_VIOLATION", rejected.errorCode.name)
        assertTrue(rejected.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "NURSE_INACTIVE" })
        assertEquals("DRAFT", service.getRoster(current.rosterId, admin).status)
        assertEquals(publishedBefore, service.publishedWard(wardId, "2026-10", admin))
    }

    @Test
    fun `team demand keeps its senior slot empty when only a junior is available`() {
        val team = staff.createTeam(wardId, "가상 A팀", null, admin).teamId
        val otherTeam = staff.createTeam(wardId, "가상 B팀", null, admin).teamId
        val date = LocalDate.parse("2026-11-30")
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        fun requirements(vararg items: StaffingRequirement) =
            service.replaceRequirements(draft.rosterId, tag(draft), ReplaceRequirementsRequest(items.toList()), admin)
        val required = StaffingRequirement(date, nightTypeId, 2, emptyList(), team)

        assertEquals("TEAM_REQUIRED_FOR_DEMAND", assertThrows(BusinessException::class.java) {
            requirements(required.copy(teamId = null))
        }.errorCode.name)
        assertEquals("TEAM_NOT_FOUND", assertThrows(BusinessException::class.java) {
            requirements(required.copy(teamId = UUID.randomUUID()))
        }.errorCode.name)
        assertEquals("DUPLICATE_REQUIREMENT", assertThrows(BusinessException::class.java) {
            requirements(required, required)
        }.errorCode.name)
        val summary = requirements(required, required.copy(teamId = otherTeam, requiredCount = 0))
        assertEquals(1, summary.staffing.seniorUnfilled)
        assertEquals("TEAM_USED_IN_DRAFT", assertThrows(BusinessException::class.java) {
            staff.deleteTeam(wardId, team, admin)
        }.errorCode.name)
        staff.deleteTeam(wardId, otherTeam, admin)
        var current = service.getRoster(draft.rosterId, admin)
        val senior = current.slots.single { it.seniorRequired }
        assertTrue(current.slots.all { it.teamId == team })
        assertTrue(service.validate(current.rosterId, tag(current), ValidateAssignmentRequest(senior.slotId, nurseId), admin)
            .hardViolations.any { it.code == "CROSS_TEAM_NOT_ALLOWED" })
        staff.assignTeam(wardId, nurseId, team, admin)
        val updated = service.getRoster(draft.rosterId, admin)
        assertTrue(updated.needsRevalidation)
        assertEquals(current.revision + 1, updated.revision)
        current = updated
        val candidate = service.validate(current.rosterId, tag(current), ValidateAssignmentRequest(senior.slotId, nurseId), admin)
        assertFalse(candidate.allowed)
        assertTrue(candidate.hardViolations.any { it.code == "SENIOR_REQUIRED" })
        val denied = assertThrows(BusinessException::class.java) {
            service.assign(current.rosterId, senior.slotId, tag(current), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
        }
        assertTrue(denied.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "SENIOR_REQUIRED" })
        jdbc.update("UPDATE roster_slots SET nurse_id=?,locked=TRUE WHERE slot_id=?", nurseId, senior.slotId)
        val confirmation = assertThrows(BusinessException::class.java) {
            service.confirm(current.rosterId, tag(current), UUID.randomUUID(), acknowledgeAll(current.rosterId), admin)
        }
        assertTrue(confirmation.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "SENIOR_REQUIRED" })
        fun generate(): GenerationJob {
            val job = service.startGeneration(current.rosterId, tag(current), UUID.randomUUID(), StartGenerationRequest(true), admin)
            service.markGenerationRunning(job.jobId)
            service.processGeneration(job.jobId)
            return service.getGenerationJob(job.jobId, admin)
        }
        val locked = generate()
        assertEquals("FAILED", locked.status)
        assertTrue(locked.diagnostics.any { it.code == "SENIOR_REQUIRED" })
        jdbc.update("UPDATE roster_slots SET nurse_id=NULL,locked=FALSE WHERE slot_id=?", senior.slotId)
        val generated = generate()
        assertEquals("PARTIAL", generated.status)
        assertTrue(generated.diagnostics.any { it.code == "SENIOR_UNFILLED" })
        current = service.getRoster(draft.rosterId, admin)
        assertEquals(1, current.staffing.seniorUnfilled)
        assertEquals(nurseId, current.slots.single { !it.seniorRequired }.assignment?.nurseId)
        service.confirm(current.rosterId, tag(current), UUID.randomUUID(), acknowledgeAll(current.rosterId), admin)
        val published = service.publishedWard(wardId, "2026-11", admin)
        assertEquals(1, published.staffing.seniorUnfilled)
        assertEquals(team, published.slots.single { it.seniorRequired }.teamId)
    }

    @Test
    fun `queued generation rechecks required setup and keeps the draft when it is gone`() {
        val draft = assign(newRoster("2026-11", LocalDate.parse("2026-11-10"), dayTypeId), nurseId)
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        // The last rosterable nurse is deactivated while the job waits in the queue.
        jdbc.update("UPDATE nurses SET active=FALSE WHERE nurse_id=?", nurseId)
        service.markGenerationRunning(job.jobId)
        service.processGeneration(job.jobId)

        val finished = service.getGenerationJob(job.jobId, admin)
        assertEquals("FAILED", finished.status)
        assertEquals(listOf("SETUP_STAFF"), finished.diagnostics.map { it.code })
        val after = service.getRoster(draft.rosterId, admin)
        assertEquals(draft.revision, after.revision)
        assertEquals(nurseId, after.slots.single().assignment?.nurseId, "unlocked assignment must not be cleared")
    }

    @Test
    fun `work pattern is enforced for candidate manual locked generation automatic and confirmation`() {
        jdbc.update("UPDATE nurses SET work_pattern='DAY_EVENING_ONLY' WHERE nurse_id=?", nurseId)
        val draft = newRoster("2026-11", LocalDate.parse("2026-11-30"), nightTypeId)
        val slot = draft.slots.single().slotId
        val validated = service.validate(draft.rosterId, tag(draft), ValidateAssignmentRequest(slot, nurseId), admin)
        assertFalse(validated.allowed)
        assertTrue(validated.hardViolations.any { it.code == "SHIFT_KIND_NOT_ALLOWED" })
        val denied = assertThrows(BusinessException::class.java) { assign(draft, nurseId) }
        assertEquals("RULE_VIOLATION", denied.errorCode.name)
        jdbc.update("UPDATE roster_slots SET nurse_id=?,locked=TRUE WHERE slot_id=?", nurseId, slot)
        val confirmed = assertThrows(BusinessException::class.java) {
            service.confirm(draft.rosterId, tag(draft), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        }
        assertTrue(confirmed.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "SHIFT_KIND_NOT_ALLOWED" })
        val locked = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(true), admin)
        service.markGenerationRunning(locked.jobId)
        service.processGeneration(locked.jobId)
        assertEquals("FAILED", service.getGenerationJob(locked.jobId, admin).status)
        jdbc.update("UPDATE roster_slots SET nurse_id=NULL,locked=FALSE WHERE slot_id=?", slot)
        val automatic = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(true), admin)
        service.markGenerationRunning(automatic.jobId)
        service.processGeneration(automatic.jobId)
        assertEquals("PARTIAL", service.getGenerationJob(automatic.jobId, admin).status)
        assertEquals(null, service.getRoster(draft.rosterId, admin).slots.single().assignment)
    }

    @BeforeEach
    fun setup() {
        listOf("mutation_replays", "generation_jobs", "approved_absences", "roster_slots", "roster_confirmation_items", "roster_confirmations", "rosters",
            "ward_night_policies", "shift_types", "staff_adjustments", "off_requests", "cross_team_support_allowances", "nurses", "ward_memberships", "audit_events", "ward_policy_revisions", "ward_teams", "wards")
            .forEach { jdbc.update("DELETE FROM $it") }
        wardId = UUID.randomUUID()
        nurseId = UUID.randomUUID()
        dayTypeId = UUID.randomUUID()
        nightTypeId = UUID.randomUUID()
        jdbc.update("INSERT INTO wards(ward_id,name,time_zone) VALUES(?,?,?)", wardId, "테스트 병동", "Asia/Seoul")
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,?,'WARD_ADMIN',TRUE)",
            wardId, admin)
        // The nurse record is linked to an account, so that account must be an active member to be rostered.
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,'test-nurse','WARD_MEMBER',TRUE)", wardId)
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active) VALUES(?,?,?,?,?,TRUE)",
            nurseId, wardId, "test-nurse", "간호사 1", "[]")
        jdbc.update("""INSERT INTO shift_types(shift_type_id,ward_id,code,display_name,kind,start_time,end_time,spans_midnight)
            VALUES(?,?,'DAY','데이','DAY','07:00:00','15:00:00',FALSE)""", dayTypeId, wardId)
        jdbc.update("""INSERT INTO shift_types(shift_type_id,ward_id,code,display_name,kind,start_time,end_time,spans_midnight)
            VALUES(?,?,'NIGHT','나이트','NIGHT','19:00:00','07:00:00',TRUE)""", nightTypeId, wardId)
    }

    @Test
    fun `the published ward table lists nurses by team, then the admin's order in the team`() {
        // Published before the ward has teams; the table follows the teams as they are now.
        val draft = assign(newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId), nurseId)
        service.confirm(draft.rosterId, tag(draft), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        val teamA = UUID.randomUUID(); val teamB = UUID.randomUUID()
        jdbc.update("INSERT INTO ward_teams(team_id,ward_id,name,sort_order) VALUES(?,?,?,?)", teamA, wardId, "가상 A팀", 2)
        jdbc.update("INSERT INTO ward_teams(team_id,ward_id,name,sort_order) VALUES(?,?,?,?)", teamB, wardId, "가상 B팀", 1)
        val senior = UUID.randomUUID(); val other = UUID.randomUUID(); val loose = UUID.randomUUID(); val gone = UUID.randomUUID()
        for ((id, name) in listOf(senior to "가 선임", other to "나 B팀", loose to "다 무소속", gone to "라 퇴사"))
            jdbc.update("INSERT INTO nurses(nurse_id,ward_id,display_name,qualifications,active) VALUES(?,?,?,'[]',TRUE)", id, wardId, name)
        jdbc.update("UPDATE nurses SET team_id=?, team_order=? WHERE nurse_id=?", teamA, 2, nurseId)
        jdbc.update("UPDATE nurses SET team_id=?, team_order=? WHERE nurse_id=?", teamA, 1, senior)
        jdbc.update("UPDATE nurses SET team_id=? WHERE nurse_id=?", teamB, other)
        jdbc.update("UPDATE nurses SET active=FALSE WHERE nurse_id=?", gone)
        val members = service.publishedWard(wardId, "2026-11", admin).members
        // B팀 sorts first; inside A팀 the admin's order wins over the name; no team comes last; an inactive nurse with nothing published is left out.
        assertEquals(listOf(other, senior, nurseId, loose), members.map { it.nurseId })
        assertEquals(listOf("가상 B팀", "가상 A팀", "가상 A팀", null), members.map { it.teamName })
        assertEquals(members, service.publishedWard(wardId, "2026-11", "test-nurse").members)
        // The admin's editing grid lists staff in the same order.
        assertEquals(listOf(other, senior, nurseId, loose, gone), eligibility.get(wardId, admin).items.map { it.nurseId })
    }

    @Test
    fun `confirm rechecks next-month day against newly published night`() {
        val october = newRoster("2026-10", LocalDate.parse("2026-10-31"), nightTypeId)
        val november = newRoster("2026-11", LocalDate.parse("2026-11-01"), dayTypeId)
        val octoberAssigned = assign(october, nurseId)
        val novemberAssigned = assign(november, nurseId)

        service.confirm(october.rosterId, tag(octoberAssigned), UUID.randomUUID(), acknowledgeAll(october.rosterId), admin)
        val conflict = assertThrows(BusinessException::class.java) {
            service.confirm(november.rosterId, tag(novemberAssigned), UUID.randomUUID(), acknowledgeAll(november.rosterId), admin)
        }
        assertEquals("RULE_VIOLATION", conflict.errorCode.name)
        assertTrue(conflict.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "REST_AFTER_NIGHT" })
        assertEquals("DRAFT", service.getRoster(november.rosterId, admin).status)
        assertThrows(BusinessException::class.java) { service.publishedWard(wardId, "2026-11", admin) }
    }

    @Test
    fun `candidate manual automatic and confirm apply a common work limit across published months`() {
        val october = newRoster("2026-10", (27..31).map { LocalDate.of(2026, 10, it) }, nightTypeId)
        val job = generation.start(october.rosterId, tag(october), UUID.randomUUID(), StartGenerationRequest(false), admin)
        val generated = waitForGeneration(job)
        assertEquals("COMPLETED", generated.status)
        val assigned = service.getRoster(october.rosterId, admin)
        assertEquals(5, assigned.staffing.assigned)
        service.confirm(october.rosterId, tag(assigned), UUID.randomUUID(), acknowledgeAll(october.rosterId), admin)

        val draft = newRoster("2026-11", LocalDate.parse("2026-11-03"), nightTypeId)
        val slot = draft.slots.single().slotId
        // Blank days and approved annual leave both preserve the preceding work count.
        assertTrue(service.validate(draft.rosterId, tag(draft), ValidateAssignmentRequest(slot, nurseId), admin)
            .hardViolations.any { it.code == "CONSECUTIVE_WORK_LIMIT" })
        service.addAbsence(
            draft.rosterId, tag(draft), UUID.randomUUID(), ApprovedAbsenceInput(
                nurseId, "APPROVED_LEAVE", Instant.parse("2026-11-01T15:00:00Z"), Instant.parse("2026-11-02T15:00:00Z"),
            ), admin,
        )
        val november = service.getRoster(draft.rosterId, admin)
        assertTrue(service.validate(november.rosterId, tag(november), ValidateAssignmentRequest(slot, nurseId), admin)
            .hardViolations.any { it.code == "CONSECUTIVE_WORK_LIMIT" })
        val manual = assertThrows(BusinessException::class.java) { assign(november, nurseId) }
        assertTrue(manual.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "CONSECUTIVE_WORK_LIMIT" })
        val automatic = waitForGeneration(generation.start(
            november.rosterId, tag(november), UUID.randomUUID(), StartGenerationRequest(false), admin,
        ))
        // Automatic placement may let the blank Nov 1 end the run (Nov 2 is leave): it fills Nov 3 and records that OF.
        assertEquals("COMPLETED", automatic.status, automatic.diagnostics.toString())
        assertEquals(1, automatic.staffing!!.assigned)
        assertTrue(automatic.diagnostics.any { it.code == "OF_SUGGESTED" })
        val autoPlaced = service.getRoster(november.rosterId, admin)
        // The OF the limit needs is among the OF days placement put on every day without work.
        val placedRests = service.listRestDays(november.rosterId, admin).items
        assertTrue(RosterRestDay(nurseId, LocalDate.parse("2026-11-01"), RestDayKind.OF, suggested = true) in placedRests)
        assertTrue(placedRests.all { it.kind == RestDayKind.OF && it.suggested })
        // Without that OF the same assignment breaks the limit again.
        service.replaceRestDays(november.rosterId, tag(autoPlaced), emptyList(), admin)

        val afterGeneration = service.getRoster(november.rosterId, admin)
        jdbc.update("UPDATE roster_slots SET nurse_id=?,locked=TRUE WHERE slot_id=?", nurseId, slot)
        val invalid = assertThrows(BusinessException::class.java) {
            service.confirm(november.rosterId, tag(afterGeneration), UUID.randomUUID(), acknowledgeAll(november.rosterId), admin)
        }
        assertTrue(invalid.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "CONSECUTIVE_WORK_LIMIT" })
        val locked = waitForGeneration(generation.start(
            november.rosterId, tag(afterGeneration), UUID.randomUUID(), StartGenerationRequest(true), admin,
        ))
        assertEquals("FAILED", locked.status)
        assertTrue(locked.diagnostics.any { it.code == "CONSECUTIVE_WORK_LIMIT" })

        // An OF on Nov 1 resets the run even though the Oct 31 night ends on its morning.
        val rest = RosterRestDay(nurseId, LocalDate.parse("2026-11-01"), RestDayKind.OF)
        service.replaceRestDays(november.rosterId, tag(afterGeneration), listOf(rest), admin)
        val withRest = service.getRoster(november.rosterId, admin)
        service.confirm(november.rosterId, tag(withRest), UUID.randomUUID(), acknowledgeAll(november.rosterId), admin)
        val replacement = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        assertEquals(listOf(rest), service.listRestDays(replacement.rosterId, admin).items)
    }

    @Test
    fun `publishing a month without assignments for a nurse cannot join disjoint unsafe runs`() {
        val oct = newRoster("2026-10", (28..31).map { LocalDate.of(2026, 10, it) }, nightTypeId)
        val dec = newRoster("2026-12", (1..2).map { LocalDate.of(2026, 12, it) }, nightTypeId)
        for (roster in listOf(oct, dec)) {
            val filled = roster.slots.fold(roster) { current, slot ->
                service.assign(current.rosterId, slot.slotId, tag(current), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
            }
            service.confirm(filled.rosterId, tag(filled), UUID.randomUUID(), acknowledgeAll(filled.rosterId), admin)
        }
        val gap = newRoster("2026-11", LocalDate.parse("2026-11-15"), nightTypeId)
        val rejected = assertThrows(BusinessException::class.java) {
            service.confirm(gap.rosterId, tag(gap), UUID.randomUUID(), acknowledgeAll(gap.rosterId), admin)
        }
        assertTrue(rejected.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "CONSECUTIVE_WORK_LIMIT" })
    }

    @Test
    fun `automatic placement states an OF on every day without work and publishes it apart from unfilled slots`() {
        val draft = newRoster("2026-11", listOf(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3)), dayTypeId)
        // Annual leave on the 10th: that day stays without an OF.
        service.addAbsence(draft.rosterId, tag(draft), UUID.randomUUID(),
            ApprovedAbsenceInput(nurseId, "APPROVED_LEAVE", Instant.parse("2026-11-09T15:00:00Z"), Instant.parse("2026-11-10T15:00:00Z")), admin)
        val job = runGeneration(service.getRoster(draft.rosterId, admin))
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        val rests = service.listRestDays(draft.rosterId, admin).items.filter { it.nurseId == nurseId }
        val offDays = rests.map { it.date }.toSet()
        assertTrue(rests.all { it.kind == RestDayKind.OF && it.suggested })
        assertEquals((1..30).map { LocalDate.of(2026, 11, it) }.toSet() - setOf(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 10)), offDays)

        // Published: the nurse sees her shifts and OF days; the ward view lists OF days apart from the slots.
        val generated = service.getRoster(draft.rosterId, admin)
        service.confirm(draft.rosterId, tag(generated), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        val mine = service.publishedMine(wardId, "2026-11", "test-nurse")
        assertEquals(2, mine.assignments.size)
        assertEquals(27, mine.restDays.count { it.kind == "OF" })
        assertTrue(mine.restDays.none { it.date == LocalDate.of(2026, 11, 10) })
        val ward = service.publishedWard(wardId, "2026-11", admin)
        assertEquals(27, ward.restDays.count { it.nurseId == nurseId && it.kind == "OF" })
        assertTrue(ward.restDays.all { it.displayName.isNotBlank() })

        // The leave day reads as VY, not as unassigned: to the nurse and the admin, but never to a colleague.
        val leave = LocalDate.of(2026, 11, 10)
        assertEquals(listOf(leave to "APPROVED_LEAVE"), mine.leaveDays.map { it.date to it.kind })
        assertEquals(listOf(nurseId to leave), ward.leaveDays.map { it.nurseId to it.date })
        assertEquals(listOf(leave), service.publishedWard(wardId, "2026-11", "test-nurse").leaveDays.map { it.date })
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active) VALUES(?,?,?,?,?,TRUE)",
            UUID.randomUUID(), wardId, "test-nurse-3", "가상 간호사 3", "[]")
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,'test-nurse-3','WARD_MEMBER',TRUE)", wardId)
        assertTrue(service.publishedWard(wardId, "2026-11", "test-nurse-3").leaveDays.isEmpty())
    }

    @Test
    fun `published calendars include long leave from another active published month and keep it private`() {
        val september = newRoster("2026-09", LocalDate.parse("2026-09-15"), dayTypeId)
        service.addAbsence(september.rosterId, tag(september), UUID.randomUUID(),
            ApprovedAbsenceInput(nurseId, "APPROVED_LEAVE", Instant.parse("2026-09-29T15:00:00Z"), Instant.parse("2026-11-02T15:00:00Z")), admin)
        val saved = service.getRoster(september.rosterId, admin)
        service.confirm(saved.rosterId, tag(saved), UUID.randomUUID(), acknowledgeAll(saved.rosterId), admin)
        val november = newRoster("2026-11", LocalDate.parse("2026-11-15"), dayTypeId)
        service.addAbsence(november.rosterId, tag(november), UUID.randomUUID(),
            ApprovedAbsenceInput(nurseId, "APPROVED_HALF_DAY", Instant.parse("2026-11-02T00:00:00Z"), Instant.parse("2026-11-02T04:00:00Z")), admin)
        val current = service.getRoster(november.rosterId, admin)
        service.confirm(current.rosterId, tag(current), UUID.randomUUID(), acknowledgeAll(current.rosterId), admin)
        val expected = listOf(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-02"))
        val mine = service.publishedMine(wardId, "2026-11", "test-nurse").leaveDays
        assertEquals(expected, mine.map { it.date })
        assertTrue(mine.all { it.kind == "APPROVED_LEAVE" }) // full leave wins, duplicate dates collapse
        val ward = service.publishedWard(wardId, "2026-11", admin).leaveDays
        assertEquals(expected, ward.filter { it.nurseId == nurseId }.map { it.date })
        assertEquals(expected, service.publishedWard(wardId, "2026-11", "test-nurse").leaveDays.map { it.date })
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active) VALUES(?,?,?,?,?,TRUE)",
            UUID.randomUUID(), wardId, "test-nurse-3", "가상 간호사 3", "[]")
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,'test-nurse-3','WARD_MEMBER',TRUE)", wardId)
        assertTrue(service.publishedWard(wardId, "2026-11", "test-nurse-3").leaveDays.isEmpty())
    }

    @Test
    fun `a manual assignment replaces an OF placement put in but not one the admin entered`() {
        val draft = newRoster("2026-11", listOf(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 5)), dayTypeId)
        jdbc.update("UPDATE wards SET max_consecutive_work_days=31 WHERE ward_id=?", wardId)
        val auto = service.getRoster(draft.rosterId, admin)
        service.replaceRestDays(draft.rosterId, tag(auto), listOf(RosterRestDay(nurseId, LocalDate.of(2026, 11, 5), RestDayKind.OF)), admin)
        jdbc.update("INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,'OF',TRUE)",
            draft.rosterId, nurseId, java.sql.Date.valueOf("2026-11-02"))
        var current = service.getRoster(draft.rosterId, admin)
        val second = current.slots.single { it.date == LocalDate.of(2026, 11, 2) }
        assertTrue(service.validate(draft.rosterId, tag(current), ValidateAssignmentRequest(second.slotId, nurseId), admin).allowed)
        current = service.assign(draft.rosterId, second.slotId, tag(current), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
        assertEquals(listOf(LocalDate.of(2026, 11, 5)), service.listRestDays(draft.rosterId, admin).items.map { it.date })
        val fifth = current.slots.single { it.date == LocalDate.of(2026, 11, 5) }
        val refused = service.validate(draft.rosterId, tag(current), ValidateAssignmentRequest(fifth.slotId, nurseId), admin)
        assertTrue(refused.hardViolations.any { it.code == "REST_DAY_ASSIGNMENT_CONFLICT" })
    }

    @Test
    fun `editing a shift type never rewrites a published roster or the rest rules checked against it`() {
        val october = assign(newRoster("2026-10", LocalDate.parse("2026-10-31"), nightTypeId), nurseId)
        val november = assign(newRoster("2026-11", LocalDate.parse("2026-11-01"), dayTypeId), nurseId)
        service.confirm(october.rosterId, tag(october), UUID.randomUUID(), acknowledgeAll(october.rosterId), admin)

        // The published night type is turned into a day type with another code.
        shiftTypes.update(wardId, nightTypeId, ShiftTypeCommand("N2", "데이로 바뀐 유형", ShiftKind.DAY,
            java.time.LocalTime.of(7, 0), java.time.LocalTime.of(15, 0), false, null, null, null, null),
            ShiftTypeService.policyEtag(0), admin)

        val published = service.publishedMine(wardId, "2026-10", "test-nurse").assignments.single()
        assertEquals("NIGHT", published.shiftType)
        assertEquals(Instant.parse("2026-10-31T10:00:00Z"), published.startsAt)
        val conflict = assertThrows(BusinessException::class.java) {
            service.confirm(november.rosterId, tag(november), UUID.randomUUID(), acknowledgeAll(november.rosterId), admin)
        }
        assertTrue(conflict.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "REST_AFTER_NIGHT" })
    }

    @Test
    fun `concurrent adjacent-month confirms cannot both publish conflicting shifts`() {
        val october = assign(newRoster("2026-10", LocalDate.parse("2026-10-31"), nightTypeId), nurseId)
        val november = assign(newRoster("2026-11", LocalDate.parse("2026-11-01"), dayTypeId), nurseId)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results = listOf(october, november).map { roster ->
                executor.submit<Boolean> {
                    start.await()
                    try {
                        service.confirm(roster.rosterId, tag(roster), UUID.randomUUID(), acknowledgeAll(roster.rosterId), admin)
                        true
                    } catch (ex: BusinessException) {
                        assertEquals("RULE_VIOLATION", ex.errorCode.name)
                        false
                    }
                }
            }
            start.countDown()
            assertEquals(1, results.count { it.get(10, TimeUnit.SECONDS) })
            assertEquals(1, listOf(october, november).count {
                service.getRoster(it.rosterId, admin).status == "PUBLISHED"
            })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `confirm rejects draft absence crossing into published prior-month shift`() {
        val november = newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId)
        val absence = ApprovedAbsenceInput(nurseId, "APPROVED_HALF_DAY",
            Instant.parse("2026-10-31T20:00:00Z"), Instant.parse("2026-11-01T03:00:00Z"))
        val added = service.addAbsence(november.rosterId, tag(november), UUID.randomUUID(), absence, admin)
        val october = newRoster("2026-10", LocalDate.parse("2026-10-31"), nightTypeId)
        val octoberAssigned = assign(october, nurseId)
        service.confirm(october.rosterId, tag(octoberAssigned), UUID.randomUUID(), acknowledgeAll(october.rosterId), admin)

        val conflict = assertThrows(BusinessException::class.java) {
            service.confirm(november.rosterId, "\"${service.etag(november.rosterId, added.rosterRevision)}\"",
                UUID.randomUUID(), acknowledgeAll(november.rosterId), admin)
        }
        assertTrue(conflict.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "APPROVED_ABSENCE_PUBLISHED_OVERLAP" })
        assertEquals("DRAFT", service.getRoster(november.rosterId, admin).status)
    }

    @Test
    fun `generation respects approved leave and publishes only after explicit confirm`() {
        val secondNurse = UUID.randomUUID()
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active) VALUES(?,?,?,?,?,TRUE)",
            secondNurse, wardId, "test-nurse-2", "간호사 2", "[]")
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,'test-nurse-2','WARD_MEMBER',TRUE)", wardId)
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        val requirements = service.replaceRequirements(draft.rosterId, tag(draft), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(LocalDate.parse("2026-11-01"), dayTypeId, 2, emptyList()),
        )), admin)
        val absent = service.addAbsence(draft.rosterId,
            "\"${service.etag(draft.rosterId, requirements.revision)}\"", UUID.randomUUID(),
            ApprovedAbsenceInput(nurseId, "APPROVED_LEAVE", Instant.parse("2026-10-31T22:00:00Z"),
                Instant.parse("2026-11-01T06:00:00Z")), admin)

        val job = generation.start(draft.rosterId,
            "\"${service.etag(draft.rosterId, absent.rosterRevision)}\"", UUID.randomUUID(),
            StartGenerationRequest(preserveLockedAssignments = true, timeLimitSeconds = 10), admin)
        var finished = service.getGenerationJob(job.jobId, admin)
        repeat(100) {
            if (finished.status !in setOf("QUEUED", "RUNNING")) return@repeat
            Thread.sleep(50)
            finished = service.getGenerationJob(job.jobId, admin)
        }
        assertEquals("PARTIAL", finished.status)
        val generated = service.getRoster(draft.rosterId, admin)
        assertEquals(1, generated.staffing.assigned)
        assertEquals(1, generated.staffing.unfilled)
        assertFalse(generated.slots.any { it.assignment?.nurseId == nurseId })
        assertThrows(BusinessException::class.java) { service.publishedWard(wardId, "2026-11", admin) }

        service.confirm(draft.rosterId, tag(generated), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        val published = service.publishedWard(wardId, "2026-11", admin)
        assertEquals(1, published.staffing.unfilled)
        assertEquals(1, published.staffing.assigned)
    }

    @Test
    fun `queued generation can be cancelled without changing draft revision`() {
        val draft = newRoster("2026-11", LocalDate.parse("2026-11-01"), dayTypeId)
        val queued = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(),
            StartGenerationRequest(preserveLockedAssignments = true), admin)
        val cancelled = service.cancelGeneration(queued.jobId, UUID.randomUUID(), admin)
        assertEquals("CANCELLED", cancelled.status)
        assertFalse(service.markGenerationRunning(queued.jobId))
        assertEquals(draft.revision, service.getRoster(draft.rosterId, admin).revision)
    }

    @Test
    fun `same-month replacement draft retains approved leave before new assignments`() {
        val original = assign(newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId), nurseId)
        val input = ApprovedAbsenceInput(nurseId, "APPROVED_LEAVE",
            Instant.parse("2026-10-31T22:00:00Z"), Instant.parse("2026-11-01T06:00:00Z"))
        val added = service.addAbsence(original.rosterId, tag(original), UUID.randomUUID(), input, admin)
        service.confirm(original.rosterId,
            "\"${service.etag(original.rosterId, added.rosterRevision)}\"", UUID.randomUUID(),
            acknowledgeAll(original.rosterId), admin)

        val copiedDraft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        // A17: the revision draft starts as a copy of the published placement; cleared here to set new demand.
        assertEquals(nurseId, copiedDraft.slots.single().assignment?.nurseId)
        val replacement = clearAssignments(copiedDraft)
        assertEquals("PUBLISHED", service.getRoster(original.rosterId, admin).status)
        assertEquals(nurseId, service.publishedWard(wardId, "2026-11", admin).slots.single().assignment?.nurseId)
        val copied = service.listAbsences(replacement.rosterId, admin).single()
        assertEquals(input.nurseId, copied.nurseId)
        assertEquals(input.kind, copied.kind)
        assertEquals(input.startsAt, copied.startsAt)
        assertEquals(input.endsAt, copied.endsAt)
        assertTrue(copied.absenceId != added.absence.absenceId)

        val requirements = service.replaceRequirements(replacement.rosterId, tag(replacement),
            ReplaceRequirementsRequest(listOf(
                StaffingRequirement(LocalDate.parse("2026-11-01"), dayTypeId, 1, emptyList()),
            )), admin)
        val slot = service.getRoster(replacement.rosterId, admin).slots.single()
        val conflict = assertThrows(BusinessException::class.java) {
            service.assign(replacement.rosterId, slot.slotId,
                "\"${service.etag(replacement.rosterId, requirements.revision)}\"",
                UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
        }
        assertEquals("RULE_VIOLATION", conflict.errorCode.name)
        assertTrue(conflict.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "APPROVED_LEAVE_OVERLAP" })
        assertEquals("PUBLISHED", service.getRoster(original.rosterId, admin).status)
        assertEquals(1, service.listAbsences(original.rosterId, admin).size)
    }

    @Test
    fun `assign replays the same idempotency key without a second mutation`() {
        val secondNurse = UUID.randomUUID()
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active) VALUES(?,?,?,?,?,TRUE)",
            secondNurse, wardId, "test-nurse-2", "간호사 2", "[]")
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,'test-nurse-2','WARD_MEMBER',TRUE)", wardId)
        val draft = newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId)
        val key = UUID.randomUUID()
        val slotId = draft.slots.single().slotId

        val first = service.assign(draft.rosterId, slotId, tag(draft), key, AssignNurseRequest(nurseId), admin)
        val replayed = service.assign(draft.rosterId, slotId, tag(draft), key, AssignNurseRequest(nurseId), admin)
        assertEquals(first, replayed)
        assertEquals(draft.revision + 1, service.getRoster(draft.rosterId, admin).revision)

        val reused = assertThrows(BusinessException::class.java) {
            service.assign(draft.rosterId, slotId, tag(draft), key, AssignNurseRequest(secondNurse), admin)
        }
        assertEquals("IDEMPOTENCY_KEY_REUSED", reused.errorCode.name)
        val current = service.getRoster(draft.rosterId, admin)
        assertEquals(draft.revision + 1, current.revision)
        assertEquals(nurseId, current.slots.single().assignment?.nurseId)
    }

    @Test
    fun `assign retry replays a response saved before slots carried their code and kind`() {
        val draft = newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId)
        val key = UUID.randomUUID()
        val slotId = draft.slots.single().slotId
        val first = service.assign(draft.rosterId, slotId, tag(draft), key, AssignNurseRequest(nurseId), admin)
        // The response as an earlier server stored it, and a later type edit the slot's own values do not follow.
        val saved = jdbc.queryForObject(
            "SELECT response_json FROM mutation_replays WHERE idempotency_key=?", String::class.java, key)!!
        val legacy = saved.replace(""""shiftCode":"DAY",""", "").replace(""""shiftKind":"DAY",""", "")
        assertFalse(legacy.contains("shiftCode") || legacy.contains("shiftKind"), legacy)
        jdbc.update("UPDATE mutation_replays SET response_json=? WHERE idempotency_key=?", legacy, key)
        jdbc.update("UPDATE shift_types SET code='D2',kind='EVENING' WHERE shift_type_id=?", dayTypeId)

        val replayed = service.assign(draft.rosterId, slotId, tag(draft), key, AssignNurseRequest(nurseId), admin)
        assertEquals(first, replayed)
        assertEquals("DAY" to "DAY", replayed.slots.single().let { it.shiftCode to it.shiftKind })
        assertEquals(draft.revision + 1, service.getRoster(draft.rosterId, admin).revision)
    }

    @Test
    fun `confirmed off request blocks candidate manual automatic and confirm but keeps the published roster`() {
        val date = LocalDate.parse("2026-11-02")
        val published = assign(newRoster("2026-11", date, dayTypeId), nurseId)
        service.confirm(published.rosterId, tag(published), UUID.randomUUID(), acknowledgeAll(published.rosterId), admin)
        val publishedBefore = service.publishedWard(wardId, "2026-11", admin)
        val draft = clearAssignments(service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID()))
        val request = offRequests.submit(wardId, nurseId, date, admin)
        // An undecided request is only a preference: the draft is not invalidated and manual assignment still works.
        assertEquals(draft.revision, service.getRoster(draft.rosterId, admin).revision)
        assertTrue(service.validate(draft.rosterId, tag(draft), ValidateAssignmentRequest(draft.slots.single().slotId, nurseId), admin).allowed)

        offRequests.confirm(wardId, request.id, admin)
        val invalidated = service.getRoster(draft.rosterId, admin)
        assertEquals(draft.revision + 1, invalidated.revision)
        assertTrue(invalidated.needsRevalidation)
        assertEquals(publishedBefore, service.publishedWard(wardId, "2026-11", admin))
        val slot = invalidated.slots.single().slotId
        val candidate = service.validate(invalidated.rosterId, tag(invalidated), ValidateAssignmentRequest(slot, nurseId), admin)
        assertTrue(candidate.hardViolations.any { it.code == "CONFIRMED_OFF_REQUEST" })
        val manual = assertThrows(BusinessException::class.java) { assign(invalidated, nurseId) }
        assertTrue(manual.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "CONFIRMED_OFF_REQUEST" })
        val automatic = waitForGeneration(generation.start(
            invalidated.rosterId, tag(invalidated), UUID.randomUUID(), StartGenerationRequest(false), admin,
        ))
        assertEquals("PARTIAL", automatic.status)
        val afterGeneration = service.getRoster(invalidated.rosterId, admin)
        assertEquals(null, afterGeneration.slots.single().assignment)
        // An assignment stored before the confirmation, kept as a locked one, fails generation and publication.
        jdbc.update("UPDATE roster_slots SET nurse_id=?,locked=TRUE WHERE slot_id=?", nurseId, slot)
        jdbc.update("DELETE FROM roster_rest_days WHERE roster_id=? AND nurse_id=? AND rest_date=?", invalidated.rosterId, nurseId, java.sql.Date.valueOf(date))
        val locked = waitForGeneration(generation.start(
            invalidated.rosterId, tag(afterGeneration), UUID.randomUUID(), StartGenerationRequest(true), admin,
        ))
        assertEquals("FAILED", locked.status)
        assertTrue(locked.diagnostics.any { it.code == "CONFIRMED_OFF_REQUEST" })
        val rejected = assertThrows(BusinessException::class.java) {
            service.confirm(afterGeneration.rosterId, tag(afterGeneration), UUID.randomUUID(), acknowledgeAll(afterGeneration.rosterId), admin)
        }
        assertTrue(rejected.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "CONFIRMED_OFF_REQUEST" })
        assertEquals(publishedBefore, service.publishedWard(wardId, "2026-11", admin))

        offRequests.withdraw(wardId, request.id, admin)
        val reopened = service.getRoster(draft.rosterId, admin)
        assertEquals(afterGeneration.revision + 1, reopened.revision)
        service.confirm(reopened.rosterId, tag(reopened), UUID.randomUUID(), acknowledgeAll(reopened.rosterId), admin)
        assertEquals("PUBLISHED", service.getRoster(reopened.rosterId, admin).status)
    }

    @Test
    fun `confirmed off resets consecutive work before a later assignment`() {
        val days = (1..5).map { LocalDate.of(2026, 11, it) } + LocalDate.of(2026, 11, 7)
        var draft = newRoster("2026-11", days, dayTypeId)
        for (date in days.take(5)) {
            val slot = draft.slots.single { it.date == date }
            draft = service.assign(draft.rosterId, slot.slotId, tag(draft), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
        }
        val later = draft.slots.single { it.date == days.last() }
        assertTrue(service.validate(draft.rosterId, tag(draft), ValidateAssignmentRequest(later.slotId, nurseId), admin)
            .hardViolations.any { it.code == "CONSECUTIVE_WORK_LIMIT" })

        val off = offRequests.submit(wardId, nurseId, LocalDate.of(2026, 11, 6), admin)
        offRequests.confirm(wardId, off.id, admin)
        draft = service.getRoster(draft.rosterId, admin)
        assertTrue(service.validate(draft.rosterId, tag(draft), ValidateAssignmentRequest(later.slotId, nurseId), admin).allowed)
        val assigned = service.assign(draft.rosterId, later.slotId, tag(draft), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
        assertEquals(nurseId, assigned.slots.single { it.slotId == later.slotId }.assignment?.nurseId)
    }

    @Test
    fun `confirmed off in a published preceding month resets the run at the boundary`() {
        val octoberDays = (26..30).map { LocalDate.of(2026, 10, it) }
        var october = newRoster("2026-10", octoberDays, dayTypeId)
        for (date in octoberDays) {
            val slot = october.slots.single { it.date == date }
            october = service.assign(october.rosterId, slot.slotId, tag(october), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
        }
        service.confirm(october.rosterId, tag(october), UUID.randomUUID(), acknowledgeAll(october.rosterId), admin)
        val november = newRoster("2026-11", LocalDate.of(2026, 11, 1), dayTypeId)
        val slot = november.slots.single()
        assertTrue(service.validate(november.rosterId, tag(november), ValidateAssignmentRequest(slot.slotId, nurseId), admin)
            .hardViolations.any { it.code == "CONSECUTIVE_WORK_LIMIT" })

        val off = offRequests.submit(wardId, nurseId, LocalDate.of(2026, 10, 31), admin)
        offRequests.confirm(wardId, off.id, admin)
        assertTrue(service.validate(november.rosterId, tag(november), ValidateAssignmentRequest(slot.slotId, nurseId), admin).allowed)
    }

    @Test
    fun `approved leave overlapping confirmed off does not reset consecutive work`() {
        val days = (1..5).map { LocalDate.of(2026, 11, it) } + LocalDate.of(2026, 11, 7)
        var draft = newRoster("2026-11", days, dayTypeId)
        for (date in days.take(5)) {
            val slot = draft.slots.single { it.date == date }
            draft = service.assign(draft.rosterId, slot.slotId, tag(draft), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
        }
        val off = offRequests.submit(wardId, nurseId, LocalDate.of(2026, 11, 6), admin)
        offRequests.confirm(wardId, off.id, admin)
        draft = service.getRoster(draft.rosterId, admin)
        service.addAbsence(draft.rosterId, tag(draft), UUID.randomUUID(),
            ApprovedAbsenceInput(nurseId, "APPROVED_LEAVE", Instant.parse("2026-11-05T15:00:00Z"),
                Instant.parse("2026-11-06T15:00:00Z")), admin)
        draft = service.getRoster(draft.rosterId, admin)
        val later = draft.slots.single { it.date == days.last() }
        assertTrue(service.validate(draft.rosterId, tag(draft), ValidateAssignmentRequest(later.slotId, nurseId), admin)
            .hardViolations.any { it.code == "CONSECUTIVE_WORK_LIMIT" })
    }

    @Test
    fun `generation tries to keep submitted off requests free and reports the ones it could not keep`() {
        val date = LocalDate.parse("2026-11-02")
        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active) VALUES(?,?,?,?,?,TRUE)",
            other, wardId, "test-nurse-2", "간호사 2", "[]")
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,'test-nurse-2','WARD_MEMBER',TRUE)", wardId)
        // Whichever nurse the default order would pick first is the one with the request.
        val first = listOf(nurseId, other).minBy { it.toString() }
        val second = listOf(nurseId, other).single { it != first }
        // A nurse's own exception request after the deadline is not a preference until an admin confirms it.
        jdbc.update("""INSERT INTO off_requests(request_id,ward_id,nurse_id,off_date,status,source,submitted_by,submitted_at,after_deadline)
            VALUES(?,?,?,?,'SUBMITTED','NURSE','test-nurse',?,TRUE)""", UUID.randomUUID(), wardId, first, date, Instant.now().toString())
        val late = newRoster("2026-11", date, dayTypeId)
        waitForGeneration(generation.start(late.rosterId, tag(late), UUID.randomUUID(), StartGenerationRequest(false), admin))
        assertEquals(first, service.getRoster(late.rosterId, admin).slots.single().assignment?.nurseId)
        jdbc.update("DELETE FROM off_requests")
        jdbc.update("DELETE FROM generation_jobs WHERE roster_id=?", late.rosterId)
        jdbc.update("DELETE FROM roster_slots WHERE roster_id=?", late.rosterId)
        jdbc.update("DELETE FROM rosters WHERE roster_id=?", late.rosterId)
        offRequests.submit(wardId, first, date, admin)

        val single = newRoster("2026-11", date, dayTypeId)
        val kept = waitForGeneration(generation.start(single.rosterId, tag(single), UUID.randomUUID(), StartGenerationRequest(false), admin))
        assertEquals("COMPLETED", kept.status)
        assertEquals(second, service.getRoster(single.rosterId, admin).slots.single().assignment?.nurseId)
        assertTrue(kept.diagnostics.none { it.code == "OFF_REQUEST_NOT_HONORED" })

        val both = service.getRoster(single.rosterId, admin).let {
            service.unassign(it.rosterId, it.slots.single().slotId, tag(it), admin)
            service.getRoster(it.rosterId, admin)
        }
        service.replaceRequirements(both.rosterId, tag(both), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(date, dayTypeId, 2, emptyList()),
        )), admin)
        val twoSlots = service.getRoster(both.rosterId, admin)
        val unmet = waitForGeneration(generation.start(twoSlots.rosterId, tag(twoSlots), UUID.randomUUID(), StartGenerationRequest(false), admin))
        assertEquals("COMPLETED", unmet.status)
        assertEquals(1, unmet.diagnostics.count { it.code == "OFF_REQUEST_NOT_HONORED" && it.severity == "SOFT" && it.affectedDate == date })
    }

    private fun runGeneration(roster: RosterView, preserveLocked: Boolean = false): GenerationJob {
        val job = service.startGeneration(roster.rosterId, tag(roster), UUID.randomUUID(), StartGenerationRequest(preserveLocked), admin)
        service.markGenerationRunning(job.jobId)
        service.processGeneration(job.jobId)
        return service.getGenerationJob(job.jobId, admin)
    }

    @Test
    fun `generation reports why each empty slot stayed empty and records its engine and policy revision`() {
        jdbc.update("UPDATE nurses SET work_pattern='DAY_EVENING_ONLY' WHERE nurse_id=?", nurseId)
        val draft = newRoster("2026-11", LocalDate.parse("2026-11-12"), nightTypeId)
        val job = runGeneration(draft)
        assertEquals("PARTIAL", job.status)
        assertEquals("HEURISTIC_V3", job.engine)
        assertEquals(0, job.sourcePolicyRevision)
        val cause = job.unfilledSlots.single()
        assertEquals(draft.slots.single().slotId, cause.slotId)
        assertEquals("NIGHT", cause.shiftCode)
        assertEquals(1, cause.candidateCount)
        assertEquals("SHIFT_KIND_NOT_ALLOWED", cause.reason)
        assertEquals(listOf(GenerationBlocker("SHIFT_KIND_NOT_ALLOWED", 1)), cause.blockers)
        // The legacy per-date diagnostics stay for older clients.
        assertTrue(job.diagnostics.any { it.code == "UNFILLED_SLOT" })
    }

    @Test
    fun `generation started before a policy change fails without touching the draft`() {
        val draft = assign(newRoster("2026-11", LocalDate.parse("2026-11-12"), dayTypeId), nurseId)
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        // A ward policy saved while the job waits (here the Night policy, which does not touch the draft revision).
        jdbc.update("INSERT INTO ward_policy_revisions(ward_id,revision,updated_at,updated_by) VALUES(?,1,?,?)",
            wardId, Instant.now().toString(), admin)
        service.markGenerationRunning(job.jobId)
        service.processGeneration(job.jobId)
        val finished = service.getGenerationJob(job.jobId, admin)
        assertEquals("FAILED", finished.status)
        assertEquals(listOf("STALE_POLICY_REVISION"), finished.diagnostics.map { it.code })
        val after = service.getRoster(draft.rosterId, admin)
        assertEquals(draft.revision, after.revision)
        assertEquals(nurseId, after.slots.single().assignment?.nurseId)
    }

    @Test
    fun `a nurse qualification changed while the job waits fails it and keeps the draft`() {
        jdbc.update("UPDATE nurses SET qualifications='[\"X\"]' WHERE nurse_id=?", nurseId)
        val created = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.replaceRequirements(created.rosterId, tag(created), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(LocalDate.parse("2026-11-12"), dayTypeId, 1, listOf("X")),
        )), admin)
        val draft = assign(service.getRoster(created.rosterId, admin), nurseId)
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        // Changed directly, as an edit that does not touch the draft revision would.
        jdbc.update("UPDATE nurses SET qualifications='[]' WHERE nurse_id=?", nurseId)
        service.markGenerationRunning(job.jobId)
        service.processGeneration(job.jobId)
        val finished = service.getGenerationJob(job.jobId, admin)
        assertEquals("FAILED", finished.status)
        assertEquals(listOf("STALE_GENERATION_INPUT"), finished.diagnostics.map { it.code })
        val after = service.getRoster(draft.rosterId, admin)
        assertEquals(draft.revision, after.revision)
        assertEquals(nurseId, after.slots.single().assignment?.nurseId)
    }

    @Test
    fun `qualification lists that only join the same text still count as a change`() {
        jdbc.update("UPDATE nurses SET qualifications='[\"A\",\"B\"]' WHERE nurse_id=?", nurseId)
        val created = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.replaceRequirements(created.rosterId, tag(created), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(LocalDate.parse("2026-11-12"), dayTypeId, 1, listOf("A")),
        )), admin)
        val draft = assign(service.getRoster(created.rosterId, admin), nurseId)
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        jdbc.update("UPDATE nurses SET qualifications='[\"A, B\"]' WHERE nurse_id=?", nurseId)
        service.markGenerationRunning(job.jobId)
        service.processGeneration(job.jobId)
        assertEquals(listOf("STALE_GENERATION_INPUT"), service.getGenerationJob(job.jobId, admin).diagnostics.map { it.code })
        assertEquals(nurseId, service.getRoster(draft.rosterId, admin).slots.single().assignment?.nurseId)
    }

    @Test
    fun `a support allowance added while the job waits fails it`() {
        val own = staff.createTeam(wardId, "가상 A팀", null, admin).teamId
        val other = staff.createTeam(wardId, "가상 B팀", null, admin).teamId
        staff.assignTeam(wardId, nurseId, own, admin)
        val created = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.replaceRequirements(created.rosterId, tag(created), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(LocalDate.parse("2026-11-12"), dayTypeId, 1, emptyList(), other),
        )), admin)
        val draft = service.getRoster(created.rosterId, admin)
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        jdbc.update("""INSERT INTO cross_team_support_allowances(allowance_id,ward_id,nurse_id,team_id,start_date,end_date,
            shift_type_ids,created_at,created_by) VALUES(?,?,?,?,?,?,'[]',?,?)""",
            UUID.randomUUID(), wardId, nurseId, other, java.sql.Date.valueOf("2026-11-01"), java.sql.Date.valueOf("2026-11-30"),
            Instant.now().toString(), admin)
        service.markGenerationRunning(job.jobId)
        service.processGeneration(job.jobId)
        val finished = service.getGenerationJob(job.jobId, admin)
        assertEquals("FAILED", finished.status)
        assertEquals(listOf("STALE_GENERATION_INPUT"), finished.diagnostics.map { it.code })
        assertEquals(null, service.getRoster(draft.rosterId, admin).slots.single().assignment)
    }

    @Test
    fun `a late nurse off request that generation ignores does not fail a waiting job`() {
        val draft = newRoster("2026-11", LocalDate.parse("2026-11-12"), dayTypeId)
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        jdbc.update("""INSERT INTO off_requests(request_id,ward_id,nurse_id,off_date,status,source,submitted_by,submitted_at,after_deadline)
            VALUES(?,?,?,?,'SUBMITTED','NURSE','test-nurse',?,TRUE)""",
            UUID.randomUUID(), wardId, nurseId, java.sql.Date.valueOf("2026-11-12"), Instant.now().toString())
        service.markGenerationRunning(job.jobId)
        service.processGeneration(job.jobId)
        val finished = service.getGenerationJob(job.jobId, admin)
        assertEquals("COMPLETED", finished.status, finished.diagnostics.toString())
    }

    @Test
    fun `local improvement moves a nurse to fill a slot the greedy pass left empty`() {
        // Nurse 1 sorts first and holds the only qualification for the overlapping mid shift; nurse 2 can only take the day.
        jdbc.update("UPDATE nurses SET nurse_id=? WHERE nurse_id=?", UUID.fromString("00000000-0000-0000-0000-000000000001"), nurseId)
        nurseId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        jdbc.update("UPDATE nurses SET qualifications='[\"X\"]' WHERE nurse_id=?", nurseId)
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,'test-nurse-2','WARD_MEMBER',TRUE)", wardId)
        val second = UUID.fromString("ffffffff-0000-0000-0000-000000000002")
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active) VALUES(?,?,?,?,?,TRUE)",
            second, wardId, "test-nurse-2", "간호사 2", "[]")
        val midTypeId = UUID.randomUUID()
        jdbc.update("""INSERT INTO shift_types(shift_type_id,ward_id,code,display_name,kind,start_time,end_time,spans_midnight)
            VALUES(?,?,'MID','미드','DAY','11:00:00','19:00:00',FALSE)""", midTypeId, wardId)
        val date = LocalDate.parse("2026-11-12")
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.replaceRequirements(draft.rosterId, tag(draft), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(date, dayTypeId, 1, emptyList()),
            StaffingRequirement(date, midTypeId, 1, listOf("X")),
        )), admin)
        val job = runGeneration(service.getRoster(draft.rosterId, admin))
        assertEquals("COMPLETED", job.status, job.toString())
        assertEquals(emptyList<GenerationUnfilledSlot>(), job.unfilledSlots)
        val slots = service.getRoster(draft.rosterId, admin).slots
        assertEquals(second, slots.single { it.shiftTypeId == dayTypeId }.assignment?.nurseId)
        assertEquals(nurseId, slots.single { it.shiftTypeId == midTypeId }.assignment?.nurseId)
    }

    private fun addNurse(id: UUID, subject: String, pattern: String = "GENERAL") {
        jdbc.update("INSERT INTO ward_memberships(ward_id,subject,role,can_view_ward_calendar) VALUES(?,?,'WARD_MEMBER',TRUE)", wardId, subject)
        jdbc.update("INSERT INTO nurses(nurse_id,ward_id,subject,display_name,qualifications,active,work_pattern) VALUES(?,?,?,?,'[]',TRUE,?)",
            id, wardId, subject, "가상 $subject", pattern)
    }

    @Test
    fun `career mix follows the team's manual order, not the hospital start month`() {
        val team = staff.createTeam(wardId, "가상 A팀", null, admin).teamId
        val ids = (1..4).map { UUID.fromString("00000000-0000-0000-0000-00000000000$it") }
        jdbc.update("UPDATE nurses SET nurse_id=? WHERE nurse_id=?", ids[0], nurseId)
        nurseId = ids[0]
        (2..4).forEach { addNurse(ids[it - 1], "test-nurse-$it") }
        // Manual order 1..4 follows the ids; by start month nurses 1 and 3 would be the upper half instead.
        listOf("2010-01", "2020-01", "2011-01", "2021-01").forEachIndexed { i, start ->
            jdbc.update("UPDATE nurses SET team_id=?,team_order=?,career_started_on=?,senior_eligible=TRUE WHERE nurse_id=?", team, i + 1, start, ids[i])
        }
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.replaceRequirements(draft.rosterId, tag(draft), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(LocalDate.parse("2026-11-12"), dayTypeId, 2, emptyList(), team),
        )), admin)
        val job = runGeneration(service.getRoster(draft.rosterId, admin))
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        assertEquals(setOf(ids[0], ids[2]), service.getRoster(draft.rosterId, admin).slots.mapNotNull { it.assignment?.nurseId }.toSet())
        assertTrue(job.diagnostics.none { it.code == "CAREER_MIX_UNMET" })

        // When the upper half cannot work Days, the two lower-half nurses alone on the shift are reported, softly.
        jdbc.update("UPDATE nurses SET work_pattern='NIGHT_ONLY' WHERE nurse_id IN (?,?)", ids[0], ids[1])
        val again = runGeneration(service.getRoster(draft.rosterId, admin))
        assertEquals("COMPLETED", again.status, again.diagnostics.toString())
        assertEquals(setOf(ids[2], ids[3]), service.getRoster(draft.rosterId, admin).slots.mapNotNull { it.assignment?.nurseId }.toSet())
        val mix = again.diagnostics.single { it.code == "CAREER_MIX_UNMET" }
        assertEquals("SOFT", mix.severity)
        assertEquals(LocalDate.parse("2026-11-12"), mix.affectedDate)
    }

    @Test
    fun `a general nurse with six Nights gets a suggested SOF unless the admin entered one`() {
        // Only explicit rest days end a run of work days, so the limit is lifted to isolate the SOF behaviour.
        jdbc.update("UPDATE wards SET max_consecutive_work_days=31 WHERE ward_id=?", wardId)
        val nights = listOf(2, 4, 6, 9, 11, 13).map { LocalDate.of(2026, 11, it) }
        val draft = newRoster("2026-11", nights, nightTypeId)
        val job = runGeneration(draft)
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        var rests = service.listRestDays(draft.rosterId, admin)
        // A target day right after a Night: Tuesday 3 November.
        assertEquals(listOf(RosterRestDay(nurseId, LocalDate.of(2026, 11, 3), RestDayKind.SOF, suggested = true)), rests.items.sof())
        assertEquals(listOf(LocalDate.of(2026, 11, 3)), job.diagnostics.filter { it.code == "SOF_SUGGESTED" }.map { it.affectedDate })

        // Generating again replaces the suggestion instead of adding a second one.
        runGeneration(service.getRoster(draft.rosterId, admin))
        rests = service.listRestDays(draft.rosterId, admin)
        assertEquals(1, rests.items.sof().size)
        assertTrue(rests.items.sof().single().suggested)

        // Saving the list unchanged keeps the mark; an SOF the admin puts in instead stops further suggestions.
        val current = service.getRoster(draft.rosterId, admin)
        service.replaceRestDays(draft.rosterId, tag(current), rests.items.map { it.copy(suggested = false) }, admin)
        assertTrue(service.listRestDays(draft.rosterId, admin).items.sof().single().suggested)
        val saved = service.getRoster(draft.rosterId, admin)
        service.replaceRestDays(draft.rosterId, tag(saved), listOf(RosterRestDay(nurseId, LocalDate.of(2026, 11, 20), RestDayKind.SOF)), admin)
        val adminOwned = runGeneration(service.getRoster(draft.rosterId, admin))
        assertTrue(adminOwned.diagnostics.none { it.code == "SOF_SUGGESTED" })
        assertEquals(listOf(RosterRestDay(nurseId, LocalDate.of(2026, 11, 20), RestDayKind.SOF)), service.listRestDays(draft.rosterId, admin).items.sof())
    }

    @Test
    fun `a Night-dedicated nurse takes the month's 15 Nights before a general nurse`() {
        // Sorting first by id, the general nurse would otherwise get every other Night.
        val dedicated = UUID.fromString("ffffffff-0000-0000-0000-000000000009")
        addNurse(dedicated, "test-nurse-night", "NIGHT_ONLY")
        jdbc.update("UPDATE wards SET max_consecutive_work_days=31 WHERE ward_id=?", wardId)
        val nights = (0 until 15).map { LocalDate.of(2026, 11, 1 + 2 * it) }
        val draft = newRoster("2026-11", nights, nightTypeId)
        val job = runGeneration(draft)
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        assertEquals(setOf(dedicated), service.getRoster(draft.rosterId, admin).slots.map { it.assignment?.nurseId }.toSet())
        assertTrue(job.diagnostics.none { it.code == "DEDICATED_NIGHT_SHORTFALL" })
        assertTrue(job.diagnostics.none { it.code == "SOF_SUGGESTED" }, "a dedicated nurse needs no SOF")
    }

    @Test
    fun `regenerating with locked shifts keeps a suggested SOF those shifts need`() {
        jdbc.update("UPDATE wards SET max_consecutive_work_days=3 WHERE ward_id=?", wardId)
        val dates = listOf(1, 2, 3, 5, 6, 7).map { LocalDate.of(2026, 11, it) }
        val draft = newRoster("2026-11", dates, dayTypeId)
        // An SOF the last run suggested on the 4th splits the six locked Days into two runs of three.
        jdbc.update("INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,'SOF',TRUE)",
            draft.rosterId, nurseId, java.sql.Date.valueOf("2026-11-04"))
        jdbc.update("UPDATE roster_slots SET nurse_id=?,locked=TRUE WHERE roster_id=?", nurseId, draft.rosterId)
        val job = runGeneration(service.getRoster(draft.rosterId, admin), preserveLocked = true)
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        assertEquals(listOf(RosterRestDay(nurseId, LocalDate.of(2026, 11, 4), RestDayKind.SOF, suggested = true)),
            service.listRestDays(draft.rosterId, admin).items.sof())
    }

    @Test
    fun `a nurse takes one Night a date, so a second Night on that date goes unfilled and does not count toward SOF`() {
        jdbc.update("UPDATE wards SET max_consecutive_work_days=31 WHERE ward_id=?", wardId)
        val early = UUID.randomUUID()
        val late = UUID.randomUUID()
        jdbc.update("""INSERT INTO shift_types(shift_type_id,ward_id,code,display_name,kind,start_time,end_time,spans_midnight)
            VALUES(?,?,'N1','새벽 나이트','NIGHT','00:00:00','06:00:00',FALSE)""", early, wardId)
        jdbc.update("""INSERT INTO shift_types(shift_type_id,ward_id,code,display_name,kind,start_time,end_time,spans_midnight)
            VALUES(?,?,'N2','저녁 나이트','NIGHT','18:00:00','23:00:00',FALSE)""", late, wardId)
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        // Six Night slots on five dates: the 11th has two, which one nurse may not both take.
        service.replaceRequirements(draft.rosterId, tag(draft), ReplaceRequirementsRequest(
            listOf(2, 4, 6, 9, 11).map { StaffingRequirement(LocalDate.of(2026, 11, it), late, 1, emptyList()) } +
                StaffingRequirement(LocalDate.of(2026, 11, 11), early, 1, emptyList()),
        ), admin)
        val job = runGeneration(service.getRoster(draft.rosterId, admin))
        assertEquals("PARTIAL", job.status, job.diagnostics.toString())
        val roster = service.getRoster(draft.rosterId, admin)
        assertEquals(5, roster.slots.count { it.assignment != null })
        assertTrue(roster.slots.filter { it.date == LocalDate.of(2026, 11, 11) }.count { it.assignment != null } == 1)
        assertEquals(0, job.diagnostics.count { it.code == "SOF_SUGGESTED" }, job.diagnostics.toString())
    }

    @Test
    fun `a kept suggested SOF does not stop the rest of the policy's SOF days being suggested`() {
        jdbc.update("UPDATE wards SET max_consecutive_work_days=3 WHERE ward_id=?", wardId)
        jdbc.update("""INSERT INTO ward_night_policies(ward_id,sof_night_threshold,sof_days,dedicated_headcount,dedicated_rotation_months,
            dedicated_min_nights,updated_by,updated_at) VALUES(?,6,2,2,3,15,?,?)""", wardId, admin, Instant.now().toString())
        val draft = newRoster("2026-11", listOf(1, 2, 3, 5, 6, 7).map { LocalDate.of(2026, 11, it) }, nightTypeId)
        // The last run suggested the 4th (which the locked Nights need) and the 9th (which they do not).
        listOf("2026-11-04", "2026-11-09").forEach {
            jdbc.update("INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,'SOF',TRUE)",
                draft.rosterId, nurseId, java.sql.Date.valueOf(it))
        }
        jdbc.update("UPDATE roster_slots SET nurse_id=?,locked=TRUE WHERE roster_id=?", nurseId, draft.rosterId)
        val job = runGeneration(service.getRoster(draft.rosterId, admin), preserveLocked = true)
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        val sof = service.listRestDays(draft.rosterId, admin).items.filter { it.kind == RestDayKind.SOF }
        assertEquals(2, sof.size, sof.toString())
        assertTrue(sof.all { it.suggested })
        assertTrue(sof.any { it.date == LocalDate.of(2026, 11, 4) })
        assertEquals(1, job.diagnostics.count { it.code == "SOF_SUGGESTED" }, job.diagnostics.toString())
    }

    @Test
    fun `a suggested SOF that splits work across published neighbouring months is kept`() {
        fun publish(month: String, days: List<Int>) {
            val roster = newRoster(month, days.map { LocalDate.parse("$month-%02d".format(it)) }, dayTypeId)
            jdbc.update("UPDATE roster_slots SET nurse_id=? WHERE roster_id=?", nurseId, roster.rosterId)
            val current = service.getRoster(roster.rosterId, admin)
            service.confirm(current.rosterId, tag(current), UUID.randomUUID(), acknowledgeAll(current.rosterId), admin)
        }
        publish("2026-10", listOf(29, 30, 31))
        publish("2026-12", listOf(1, 2, 3))
        val draft = newRoster("2026-11", LocalDate.of(2026, 11, 25), dayTypeId)
        // Without a rest day in November, the three October and three December Days would form one run of six.
        jdbc.update("INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,'SOF',TRUE)",
            draft.rosterId, nurseId, java.sql.Date.valueOf("2026-11-20"))
        val job = runGeneration(service.getRoster(draft.rosterId, admin))
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        assertEquals(listOf(RosterRestDay(nurseId, LocalDate.of(2026, 11, 20), RestDayKind.SOF, suggested = true)),
            service.listRestDays(draft.rosterId, admin).items.sof())
    }

    @Test
    fun `suggested SOF days that overlap newly published leave are dropped together`() {
        val october = newRoster("2026-10", LocalDate.of(2026, 10, 10), dayTypeId)
        jdbc.update("UPDATE roster_slots SET nurse_id=? WHERE roster_id=?", nurseId, october.rosterId)
        val draft = newRoster("2026-11", LocalDate.of(2026, 11, 20), dayTypeId)
        // The last run suggested the 1st and 2nd; then October is published with leave running into both.
        listOf("2026-11-01", "2026-11-02").forEach {
            jdbc.update("INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,'SOF',TRUE)",
                draft.rosterId, nurseId, java.sql.Date.valueOf(it))
        }
        jdbc.update("INSERT INTO approved_absences(absence_id,roster_id,nurse_id,kind,starts_at,ends_at) VALUES(?,?,?,'APPROVED_LEAVE',?,?)",
            UUID.randomUUID(), october.rosterId, nurseId, "2026-10-31T00:00:00Z", "2026-11-02T15:00:00Z")
        val current = service.getRoster(october.rosterId, admin)
        service.confirm(current.rosterId, tag(current), UUID.randomUUID(), acknowledgeAll(current.rosterId), admin)

        val job = runGeneration(service.getRoster(draft.rosterId, admin))
        assertEquals("COMPLETED", job.status, job.diagnostics.toString())
        assertEquals(emptyList<RosterRestDay>(), service.listRestDays(draft.rosterId, admin).items.sof())
        // The leave days get no OF: annual leave cannot hold a rest day.
        assertTrue(service.listRestDays(draft.rosterId, admin).items.none { it.date <= LocalDate.of(2026, 11, 2) })
        assertEquals(nurseId, service.getRoster(draft.rosterId, admin).slots.single().assignment?.nurseId)
    }

    @Test
    fun `a generation cancelled before it runs keeps the suggested SOF days`() {
        val draft = newRoster("2026-11", LocalDate.of(2026, 11, 20), dayTypeId)
        jdbc.update("INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,'SOF',TRUE)",
            draft.rosterId, nurseId, java.sql.Date.valueOf("2026-11-05"))
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        service.markGenerationRunning(job.jobId)
        jdbc.update("UPDATE generation_jobs SET cancel_requested=TRUE WHERE job_id=?", job.jobId)
        service.processGeneration(job.jobId)
        assertEquals("CANCELLED", service.getGenerationJob(job.jobId, admin).status)
        assertEquals(1, service.listRestDays(draft.rosterId, admin).items.size)
        assertEquals(draft.revision, service.getRoster(draft.rosterId, admin).revision)
    }

    @Test
    fun `a generation out of time before placement keeps the draft and its suggested SOF days`() {
        val draft = assign(newRoster("2026-11", LocalDate.of(2026, 11, 20), dayTypeId), nurseId)
        jdbc.update("INSERT INTO roster_rest_days(roster_id,nurse_id,rest_date,kind,suggested) VALUES(?,?,?,'SOF',TRUE)",
            draft.rosterId, nurseId, java.sql.Date.valueOf("2026-11-05"))
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        service.markGenerationRunning(job.jobId)
        // The limit is already spent when the run reaches placement (as if the work before it had taken that long).
        jdbc.update("UPDATE generation_jobs SET time_limit_seconds=0 WHERE job_id=?", job.jobId)
        service.processGeneration(job.jobId)
        val finished = service.getGenerationJob(job.jobId, admin)
        assertEquals("TIMED_OUT", finished.status)
        assertEquals(null, finished.resultRosterRevision)
        val after = service.getRoster(draft.rosterId, admin)
        assertEquals(draft.revision, after.revision)
        assertEquals(nurseId, after.slots.single().assignment?.nurseId)
        assertEquals(1, service.listRestDays(draft.rosterId, admin).items.size)
    }

    @Test
    fun `a generation checks and places with the one calendar it read`() {
        val draft = newRoster("2026-11", LocalDate.of(2026, 11, 20), dayTypeId)
        val job = service.startGeneration(draft.rosterId, tag(draft), UUID.randomUUID(), StartGenerationRequest(false), admin)
        service.markGenerationRunning(job.jobId)
        var reads = 0
        Mockito.doAnswer { call ->
            val target = call.callRealMethod()
            // A public holiday imported right after the input check (holidays are not ward-locked).
            if (++reads == 1) jdbc.update("INSERT INTO public_holidays(holiday_date,kind,name) VALUES(DATE '2026-11-20','PUBLIC_HOLIDAY','테스트')")
            target
        }.`when`(targetPolicies).monthTarget(anyValue(), anyValue(), anyValue())
        try {
            service.processGeneration(job.jobId)
        } finally {
            Mockito.reset(targetPolicies)
            jdbc.update("DELETE FROM public_holidays")
        }
        assertEquals("COMPLETED", service.getGenerationJob(job.jobId, admin).status)
        assertEquals(1, reads, "the input check and placement read the calendar once")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> anyValue(): T {
        ArgumentMatchers.any<T>()
        return null as T
    }

    @Test
    fun `a revision draft copies the published roster and the comparison shows only what changed`() {
        val other = UUID.randomUUID()
        addNurse(other, "test-nurse-2")
        val dates = listOf(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3))
        val first = newRoster("2026-11", dates, dayTypeId)
        var current = first
        current.slots.forEach { slot ->
            service.assign(current.rosterId, slot.slotId, tag(current), UUID.randomUUID(), AssignNurseRequest(nurseId, locked = slot.date == dates[0]), admin)
            current = service.getRoster(current.rosterId, admin)
        }
        val leave = ApprovedAbsenceInput(nurseId, "APPROVED_LEAVE", Instant.parse("2026-11-19T15:00:00Z"), Instant.parse("2026-11-20T15:00:00Z"))
        val withLeave = service.addAbsence(current.rosterId, tag(current), UUID.randomUUID(), leave, admin)
        current = service.getRoster(current.rosterId, admin)
        service.replaceRestDays(current.rosterId, tag(current), listOf(RosterRestDay(other, LocalDate.of(2026, 11, 10), RestDayKind.OF)), admin)
        current = service.getRoster(current.rosterId, admin)
        service.confirm(current.rosterId, tag(current), UUID.randomUUID(), acknowledgeAll(current.rosterId), admin)
        val firstPublished = service.getRoster(first.rosterId, admin)
        assertTrue(withLeave.rosterRevision < firstPublished.revision)

        // Only one publication: nothing to compare yet.
        val alone = service.publishedWardChanges(wardId, "2026-11", admin)
        assertEquals(null, alone.previousRevision)
        assertEquals(emptyList<ShiftChange>(), alone.changes)
        assertEquals(listOf(firstPublished.revision), service.publishedHistory(wardId, "2026-11", "test-nurse").items.map { it.revision })

        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        assertTrue(draft.revision > firstPublished.revision)
        assertEquals(firstPublished.slots.map { Triple(it.date, it.assignment?.nurseId, it.assignment?.locked) },
            draft.slots.map { Triple(it.date, it.assignment?.nurseId, it.assignment?.locked) })
        assertTrue(draft.slots.map { it.slotId }.none { it in firstPublished.slots.map { s -> s.slotId } })
        assertEquals(1, service.listAbsences(draft.rosterId, admin).size)
        assertEquals(1, service.listRestDays(draft.rosterId, admin).items.size)
        val unchanged = service.draftChanges(draft.rosterId, admin)
        assertEquals(firstPublished.revision, unchanged.baseRevision)
        assertEquals(emptyList<ShiftChange>(), unchanged.changes)
        assertEquals(emptyList<AffectedAssignment>(), unchanged.affectedAssignments)

        // Move the 3rd from nurse 1 to nurse 2; the published roster stays in force until the draft is confirmed.
        val third = draft.slots.single { it.date == dates[1] }.slotId
        service.unassign(draft.rosterId, third, tag(draft), admin)
        var edited = service.getRoster(draft.rosterId, admin)
        service.assign(edited.rosterId, third, tag(edited), UUID.randomUUID(), AssignNurseRequest(other), admin)
        edited = service.getRoster(draft.rosterId, admin)
        val changed = service.draftChanges(draft.rosterId, admin)
        assertEquals(listOf(dates[1]), changed.changedDates)
        assertEquals(setOf(nurseId, other), changed.affectedNurses.map { it.nurseId }.toSet())
        assertEquals(listOf(nurseId), changed.changes.single().before.map { it.nurseId })
        assertEquals(listOf(other), changed.changes.single().after.map { it.nurseId })
        assertEquals(nurseId, service.publishedWard(wardId, "2026-11", admin).slots.single { it.date == dates[1] }.assignment?.nurseId)

        service.confirm(edited.rosterId, tag(edited), UUID.randomUUID(), acknowledgeAll(edited.rosterId), admin)
        val second = service.getRoster(draft.rosterId, admin)
        val history = service.publishedHistory(wardId, "2026-11", "test-nurse").items
        assertEquals(listOf(second.revision, firstPublished.revision), history.map { it.revision })
        assertEquals(listOf(true, false), history.map { it.current })

        val ward = service.publishedWardChanges(wardId, "2026-11", "test-nurse")
        assertEquals(second.revision, ward.revision)
        assertEquals(firstPublished.revision, ward.previousRevision)
        assertEquals(listOf(dates[1]), ward.changedDates)
        assertEquals("DAY", ward.changes.single().shiftCode)
        assertEquals(listOf(nurseId), ward.changes.single().before.map { it.nurseId })
        assertEquals(listOf(other), ward.changes.single().after.map { it.nurseId })

        val mine = service.publishedMineChanges(wardId, "2026-11", "test-nurse")
        assertEquals(listOf(dates[1]), mine.changes.map { it.date })
        assertEquals(listOf("DAY"), mine.changes.single().before.map { it.shiftType })
        assertEquals(emptyList<PersonalAssignment>(), mine.changes.single().after)
        val theirs = service.publishedMineChanges(wardId, "2026-11", "test-nurse-2")
        assertEquals(emptyList<PersonalAssignment>(), theirs.changes.single().before)
        assertEquals(listOf("DAY"), theirs.changes.single().after.map { it.shiftType })
    }

    @Test
    fun `a revision draft lists copied assignments that break a hard rule now`() {
        val date = LocalDate.of(2026, 11, 2)
        val published = assign(newRoster("2026-11", date, dayTypeId), nurseId)
        service.confirm(published.rosterId, tag(published), UUID.randomUUID(), acknowledgeAll(published.rosterId), admin)
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        // Confirmed after publication: the copied assignment now breaks the rule.
        offRequests.confirm(wardId, offRequests.submit(wardId, nurseId, date, admin).id, admin)
        val changes = service.draftChanges(draft.rosterId, admin)
        val affected = changes.affectedAssignments.single()
        assertEquals(nurseId, affected.nurseId)
        assertEquals(date, affected.date)
        assertTrue(affected.violations.any { it.code == "CONFIRMED_OFF_REQUEST" })
        assertEquals(listOf(date), changes.changedDates)
        assertEquals(listOf(nurseId), changes.affectedNurses.map { it.nurseId })
        assertEquals(emptyList<ShiftChange>(), changes.changes)
    }

    @Test
    fun `leave approved after publication can overlap a copied assignment and blocks only the revision draft`() {
        val date = LocalDate.of(2026, 11, 2)
        val leave = ApprovedAbsenceInput(nurseId, "APPROVED_LEAVE", Instant.parse("2026-11-01T15:00:00Z"), Instant.parse("2026-11-02T15:00:00Z"))
        val first = assign(newRoster("2026-11", date, dayTypeId), nurseId)
        // A first draft still refuses it: move the assignment first.
        val refused = assertThrows(BusinessException::class.java) { service.addAbsence(first.rosterId, tag(first), UUID.randomUUID(), leave, admin) }
        assertEquals("ABSENCE_ASSIGNMENT_OVERLAP", refused.errorCode.name)
        service.confirm(first.rosterId, tag(first), UUID.randomUUID(), acknowledgeAll(first.rosterId), admin)
        val publishedBefore = service.publishedWard(wardId, "2026-11", admin)

        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.addAbsence(draft.rosterId, tag(draft), UUID.randomUUID(), leave, admin)
        val affected = service.draftChanges(draft.rosterId, admin).affectedAssignments.single()
        assertEquals(date, affected.date)
        assertTrue(affected.violations.any { it.code == "APPROVED_LEAVE_OVERLAP" })
        val withLeave = service.getRoster(draft.rosterId, admin)
        val blocked = assertThrows(BusinessException::class.java) {
            service.confirm(draft.rosterId, tag(withLeave), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        }
        assertTrue(blocked.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "APPROVED_LEAVE_OVERLAP" })
        assertEquals(publishedBefore, service.publishedWard(wardId, "2026-11", admin))

        val moved = clearAssignments(withLeave)
        assertEquals(emptyList<AffectedAssignment>(), service.draftChanges(draft.rosterId, admin).affectedAssignments)
        service.confirm(draft.rosterId, tag(moved), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        assertEquals(null, service.publishedWard(wardId, "2026-11", admin).slots.single().assignment)
    }

    @Test
    fun `a revision draft takes code, kind and times together from the current shift type`() {
        val date = LocalDate.of(2026, 11, 2)
        val published = assign(newRoster("2026-11", date, dayTypeId), nurseId)
        service.confirm(published.rosterId, tag(published), UUID.randomUUID(), acknowledgeAll(published.rosterId), admin)
        // The type is edited after publication (as the shift type settings would).
        jdbc.update("UPDATE shift_types SET code='N2',kind='NIGHT',start_time='23:00:00',end_time='07:00:00',spans_midnight=TRUE WHERE shift_type_id=?", dayTypeId)
        val slot = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID()).slots.single()
        assertEquals("N2", slot.shiftCode)
        assertEquals(ShiftKind.NIGHT.name, slot.shiftKind.toString())
        assertEquals(Instant.parse("2026-11-02T14:00:00Z"), slot.startAt)
        assertEquals(Instant.parse("2026-11-02T22:00:00Z"), slot.endAt)
        // The published roster keeps what it was published with.
        val kept = service.publishedWard(wardId, "2026-11", admin).slots.single()
        assertEquals("DAY", kept.shiftCode)
        assertEquals(Instant.parse("2026-11-01T22:00:00Z"), kept.startAt)
    }

    @Test
    fun `a shift whose times change with the same nurse counts as a change`() {
        val date = LocalDate.of(2026, 11, 2)
        val published = assign(newRoster("2026-11", date, dayTypeId), nurseId)
        service.confirm(published.rosterId, tag(published), UUID.randomUUID(), acknowledgeAll(published.rosterId), admin)
        jdbc.update("UPDATE shift_types SET start_time='08:00:00',end_time='16:00:00' WHERE shift_type_id=?", dayTypeId)
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        val changes = service.draftChanges(draft.rosterId, admin)
        assertEquals(listOf(date), changes.changedDates)
        assertEquals(listOf(nurseId), changes.affectedNurses.map { it.nurseId })
        val change = changes.changes.single()
        assertEquals(Instant.parse("2026-11-01T22:00:00Z"), change.before.single().startsAt)
        assertEquals(Instant.parse("2026-11-01T23:00:00Z"), change.after.single().startsAt)
        assertEquals(Instant.parse("2026-11-02T07:00:00Z"), change.after.single().endsAt)

        service.confirm(draft.rosterId, tag(draft), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        val ward = service.publishedWardChanges(wardId, "2026-11", admin)
        assertEquals(listOf(date), ward.changedDates)
        assertEquals(Instant.parse("2026-11-01T22:00:00Z"), ward.changes.single().before.single().startsAt)
        assertEquals(Instant.parse("2026-11-01T23:00:00Z"), ward.changes.single().after.single().startsAt)
        assertEquals(listOf(date), service.publishedMineChanges(wardId, "2026-11", "test-nurse").changes.map { it.date })
    }

    @Test
    fun `publication history orders by the actual time and then the revision`() {
        val date = LocalDate.of(2026, 11, 2)
        val first = assign(newRoster("2026-11", date, dayTypeId), nurseId)
        service.confirm(first.rosterId, tag(first), UUID.randomUUID(), acknowledgeAll(first.rosterId), admin)
        val draft = clearAssignments(service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID()))
        service.confirm(draft.rosterId, tag(draft), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        val firstRevision = service.getRoster(first.rosterId, admin).revision
        val secondRevision = service.getRoster(draft.rosterId, admin).revision
        // Instant text drops zero fractions, so "…00Z" sorts after the later "…00.500Z" as text.
        jdbc.update("UPDATE rosters SET published_at='2026-11-01T00:00:00Z' WHERE roster_id=?", first.rosterId)
        jdbc.update("UPDATE rosters SET published_at='2026-11-01T00:00:00.500Z' WHERE roster_id=?", draft.rosterId)
        assertEquals(listOf(secondRevision, firstRevision), service.publishedHistory(wardId, "2026-11", admin).items.map { it.revision })
        assertEquals(firstRevision, service.publishedWardChanges(wardId, "2026-11", admin).previousRevision)
        // Published at the same instant: the revision decides.
        jdbc.update("UPDATE rosters SET published_at='2026-11-01T00:00:00Z' WHERE roster_id=?", draft.rosterId)
        assertEquals(listOf(secondRevision, firstRevision), service.publishedHistory(wardId, "2026-11", admin).items.map { it.revision })
        assertEquals(firstRevision, service.publishedWardChanges(wardId, "2026-11", admin).previousRevision)
    }

    @Test
    fun `a revision draft refuses a copied shift that the ward's clock change makes empty`() {
        jdbc.update("UPDATE wards SET time_zone='America/New_York' WHERE ward_id=?", wardId)
        val published = assign(newRoster("2026-03", LocalDate.of(2026, 3, 8), dayTypeId), nurseId)
        service.confirm(published.rosterId, tag(published), UUID.randomUUID(), acknowledgeAll(published.rosterId), admin)
        // 02:30 does not exist on the spring-forward day: both ends land on 03:30 EDT, a zero-length shift.
        jdbc.update("UPDATE shift_types SET start_time='02:30:00',end_time='03:30:00' WHERE shift_type_id=?", dayTypeId)
        val refused = assertThrows(BusinessException::class.java) {
            service.createRoster(wardId, CreateRosterRequest("2026-03"), admin, UUID.randomUUID())
        }
        assertEquals("INVALID_SHIFT_INTERVAL", refused.errorCode.name)
        assertEquals(1, service.listRosters(wardId, "2026-03", admin).size)
    }

    @Test
    fun `a nurse sees a shift whose code alone changed`() {
        val date = LocalDate.of(2026, 11, 2)
        val published = assign(newRoster("2026-11", date, dayTypeId), nurseId)
        service.confirm(published.rosterId, tag(published), UUID.randomUUID(), acknowledgeAll(published.rosterId), admin)
        jdbc.update("UPDATE shift_types SET code='D2' WHERE shift_type_id=?", dayTypeId)
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.confirm(draft.rosterId, tag(draft), UUID.randomUUID(), acknowledgeAll(draft.rosterId), admin)
        assertEquals(listOf(date), service.publishedWardChanges(wardId, "2026-11", admin).changedDates)
        val mine = service.publishedMineChanges(wardId, "2026-11", "test-nurse").changes.single()
        assertEquals(listOf("DAY"), mine.before.map { it.shiftType })
        assertEquals(listOf("D2"), mine.after.map { it.shiftType })
    }

    @Test
    fun `a revision draft numbers above every revision the month has had`() {
        val first = assign(newRoster("2026-11", LocalDate.of(2026, 11, 2), dayTypeId), nurseId)
        service.confirm(first.rosterId, tag(first), UUID.randomUUID(), acknowledgeAll(first.rosterId), admin)
        val second = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        service.confirm(second.rosterId, tag(second), UUID.randomUUID(), acknowledgeAll(second.rosterId), admin)
        // An older publication numbered above the active one (e.g. rows from before A17).
        jdbc.update("UPDATE rosters SET revision=100 WHERE roster_id=?", first.rosterId)
        val third = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        assertTrue(third.revision > 100)
        service.confirm(third.rosterId, tag(third), UUID.randomUUID(), acknowledgeAll(third.rosterId), admin)
        val revisions = service.publishedHistory(wardId, "2026-11", admin).items.map { it.revision }
        assertEquals(revisions.size, revisions.toSet().size)
    }

    @Test
    fun `moving a nurse to another shift that day is one step, and a refused move keeps the old shift`() {
        val date = LocalDate.parse("2026-11-12")
        val created = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        val draft = service.replaceRequirements(created.rosterId, tag(created), ReplaceRequirementsRequest(listOf(
            StaffingRequirement(date, dayTypeId, 1, emptyList()), StaffingRequirement(date, nightTypeId, 1, emptyList()),
        )), admin).let { service.getRoster(created.rosterId, admin) }
        val day = draft.slots.first { it.shiftTypeId == dayTypeId }.slotId
        val night = draft.slots.first { it.shiftTypeId == nightTypeId }.slotId
        val placed = service.assign(draft.rosterId, day, tag(draft), UUID.randomUUID(), AssignNurseRequest(nurseId, true), admin)
        jdbc.update("UPDATE nurses SET work_pattern='DAY_EVENING_ONLY' WHERE nurse_id=?", nurseId)
        val refused = assertThrows(BusinessException::class.java) {
            service.assign(placed.rosterId, night, tag(placed), UUID.randomUUID(), AssignNurseRequest(nurseId, true, day), admin)
        }
        assertEquals("RULE_VIOLATION", refused.errorCode.name)
        val kept = service.getRoster(placed.rosterId, admin)
        assertEquals(nurseId, kept.slots.first { it.slotId == day }.assignment?.nurseId)
        assertEquals(placed.revision, kept.revision)
        // Only the same nurse's slot on the same date can be released this way.
        val wrong = assertThrows(BusinessException::class.java) {
            service.assign(kept.rosterId, night, tag(kept), UUID.randomUUID(), AssignNurseRequest(UUID.randomUUID(), true, day), admin)
        }
        assertEquals("SLOT_NOT_FOUND", wrong.errorCode.name)
        jdbc.update("UPDATE nurses SET work_pattern='GENERAL' WHERE nurse_id=?", nurseId)
        val moved = service.assign(kept.rosterId, night, tag(kept), UUID.randomUUID(), AssignNurseRequest(nurseId, true, day), admin)
        assertNull(moved.slots.first { it.slotId == day }.assignment)
        assertEquals(nurseId, moved.slots.first { it.slotId == night }.assignment?.nurseId)
        assertEquals(kept.revision + 1, moved.revision)
    }

    @Test
    fun `discarding a revision draft keeps the published roster and lets the next edit start a fresh copy`() {
        val first = assign(newRoster("2026-11", LocalDate.of(2026, 11, 2), dayTypeId), nurseId)
        service.confirm(first.rosterId, tag(first), UUID.randomUUID(), acknowledgeAll(first.rosterId), admin)
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        val slotId = draft.slots.first { it.assignment != null }.slotId
        val edited = service.getRoster(draft.rosterId, admin).let { service.unassign(it.rosterId, slotId, tag(it), admin) }
        assertTrue(edited > draft.revision)
        // Only an admin, only with the current revision.
        val nurse = assertThrows(BusinessException::class.java) { service.discardDraft(draft.rosterId, tag(service.getRoster(draft.rosterId, admin)), "test-nurse") }
        assertEquals("WARD_ADMIN_REQUIRED", nurse.errorCode.name)
        val stale = assertThrows(BusinessException::class.java) { service.discardDraft(draft.rosterId, tag(draft), admin) }
        assertEquals("STALE_ROSTER_REVISION", stale.errorCode.name)
        service.discardDraft(draft.rosterId, tag(service.getRoster(draft.rosterId, admin)), admin)
        assertEquals(listOf("PUBLISHED"), service.listRosters(wardId, "2026-11", admin).map { it.status })
        assertEquals(1, service.publishedWard(wardId, "2026-11", admin).slots.count { it.assignment != null })
        // A published roster itself is never discarded.
        val published = service.getRoster(first.rosterId, admin)
        val notDraft = assertThrows(BusinessException::class.java) { service.discardDraft(first.rosterId, tag(published), admin) }
        assertEquals("NOT_DRAFT", notDraft.errorCode.name)
        val again = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        assertEquals(1, again.slots.count { it.assignment != null })
    }

    @Test
    fun `confirming a draft opened before A17 numbers it above every revision of the month`() {
        val first = assign(newRoster("2026-11", LocalDate.of(2026, 11, 2), dayTypeId), nurseId)
        service.confirm(first.rosterId, tag(first), UUID.randomUUID(), acknowledgeAll(first.rosterId), admin)
        val publishedRevision = service.getRoster(first.rosterId, admin).revision
        // A draft opened before revision drafts started above the published one: one below it.
        val draft = service.createRoster(wardId, CreateRosterRequest("2026-11"), admin, UUID.randomUUID())
        jdbc.update("UPDATE rosters SET revision=?,base_roster_id=NULL WHERE roster_id=?", publishedRevision - 1, draft.rosterId)
        val legacy = service.getRoster(draft.rosterId, admin)
        service.confirm(legacy.rosterId, tag(legacy), UUID.randomUUID(), acknowledgeAll(legacy.rosterId), admin)
        val revisions = service.publishedHistory(wardId, "2026-11", admin).items.map { it.revision }
        assertEquals(listOf(publishedRevision + 1, publishedRevision), revisions)
        assertEquals(publishedRevision, service.publishedWardChanges(wardId, "2026-11", admin).previousRevision)
    }

    @Test
    fun `published comparisons need a published roster and the ward view, and draft changes need an admin`() {
        val none = assertThrows(BusinessException::class.java) { service.publishedWardChanges(wardId, "2026-11", admin) }
        assertEquals("PUBLISHED_ROSTER_NOT_FOUND", none.errorCode.name)
        assertEquals(emptyList<PublishedRevision>(), service.publishedHistory(wardId, "2026-11", "test-nurse").items)
        val published = assign(newRoster("2026-11", LocalDate.of(2026, 11, 2), dayTypeId), nurseId)
        service.confirm(published.rosterId, tag(published), UUID.randomUUID(), acknowledgeAll(published.rosterId), admin)
        jdbc.update("UPDATE ward_memberships SET can_view_ward_calendar=FALSE WHERE subject='test-nurse'")
        val noView = assertThrows(BusinessException::class.java) { service.publishedWardChanges(wardId, "2026-11", "test-nurse") }
        assertEquals("WARD_CALENDAR_VIEW_REQUIRED", noView.errorCode.name)
        assertEquals(emptyList<PersonalChange>(), service.publishedMineChanges(wardId, "2026-11", "test-nurse").changes)
        val outsider = assertThrows(BusinessException::class.java) { service.publishedHistory(wardId, "2026-11", "someone-else") }
        assertEquals("WARD_NOT_FOUND", outsider.errorCode.name)
        assertThrows(BusinessException::class.java) { service.draftChanges(published.rosterId, "test-nurse") }
    }

    /** Unassigns every slot of a (revision) draft and returns it as it now stands. */
    @Test
    fun `explicit grid rest replacement preserves OF and SOF on rejected work and clears them only on success`() {
        var draft = newRoster("2026-11", listOf(LocalDate.parse("2026-11-02"), LocalDate.parse("2026-11-05")), dayTypeId)
        for ((index, kind) in listOf(RestDayKind.OF, RestDayKind.SOF).withIndex()) {
            val slot = draft.slots.sortedBy { it.date }[index]
            val rest = RosterRestDay(nurseId, slot.date, kind)
            service.replaceRestDays(draft.rosterId, tag(draft), listOf(rest), admin)
            draft = service.getRoster(draft.rosterId, admin)
            jdbc.update("UPDATE nurses SET work_pattern='NIGHT_ONLY' WHERE nurse_id=?", nurseId)
            val rejected = assertThrows(BusinessException::class.java) {
                service.assign(draft.rosterId, slot.slotId, tag(draft), UUID.randomUUID(), AssignNurseRequest(nurseId, true, clearRestDay = true), admin)
            }
            assertTrue(rejected.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "SHIFT_KIND_NOT_ALLOWED" })
            assertEquals(listOf(rest), service.listRestDays(draft.rosterId, admin).items)
            assertEquals(draft.revision, service.getRoster(draft.rosterId, admin).revision)
            jdbc.update("UPDATE nurses SET work_pattern='GENERAL' WHERE nurse_id=?", nurseId)
            assertThrows(BusinessException::class.java) {
                service.assign(draft.rosterId, slot.slotId, tag(draft), UUID.randomUUID(), AssignNurseRequest(nurseId), admin)
            } // default request still respects manual rest days
            val key = UUID.randomUUID()
            val input = AssignNurseRequest(nurseId, true, clearRestDay = true)
            val placed = service.assign(draft.rosterId, slot.slotId, tag(draft), key, input, admin)
            assertEquals(placed, service.assign(draft.rosterId, slot.slotId, tag(draft), key, input, admin))
            assertTrue(service.listRestDays(draft.rosterId, admin).items.isEmpty())
            assertEquals(nurseId, placed.slots.single { it.slotId == slot.slotId }.assignment?.nurseId)
            assertEquals(draft.revision + 1, placed.revision)
            draft = placed
        }
    }

    @Test
    fun `clearing a grid rest day never bypasses a confirmed off request`() {
        val date = LocalDate.parse("2026-11-02")
        val draft = newRoster("2026-11", date, dayTypeId)
        val off = offRequests.submit(wardId, nurseId, date, admin)
        offRequests.confirm(wardId, off.id, admin)
        val current = service.getRoster(draft.rosterId, admin)
        val rest = RosterRestDay(nurseId, date, RestDayKind.OF)
        service.replaceRestDays(current.rosterId, tag(current), listOf(rest), admin)
        val before = service.getRoster(draft.rosterId, admin)
        val refused = assertThrows(BusinessException::class.java) {
            service.assign(before.rosterId, before.slots.single().slotId, tag(before), UUID.randomUUID(), AssignNurseRequest(nurseId, clearRestDay = true), admin)
        }
        assertTrue(refused.ruleViolations.filterIsInstance<RuleDiagnostic>().any { it.code == "CONFIRMED_OFF_REQUEST" })
        assertEquals(before.revision, service.getRoster(before.rosterId, admin).revision)
        assertEquals(listOf(rest), service.listRestDays(before.rosterId, admin).items)
    }

    @Test
    fun `grid OFF transition is atomic and accepts only placements replaced by a rest day`() {
        val draft = assign(newRoster("2026-11", LocalDate.parse("2026-11-02"), dayTypeId), nurseId)
        val slot = draft.slots.single()
        val rest = RosterRestDay(nurseId, slot.date, RestDayKind.OF)
        val other = newRoster("2026-12", LocalDate.parse("2026-12-02"), dayTypeId).slots.single().slotId
        for ((items, ids) in listOf(emptyList<RosterRestDay>() to listOf(slot.slotId), listOf(rest) to listOf(slot.slotId, other), listOf(rest) to listOf(slot.slotId, slot.slotId))) {
            assertThrows(BusinessException::class.java) { service.replaceRestDays(draft.rosterId, tag(draft), items, admin, ids) }
            assertEquals(draft.revision, service.getRoster(draft.rosterId, admin).revision)
            assertEquals(nurseId, service.getRoster(draft.rosterId, admin).slots.single().assignment?.nurseId)
            assertTrue(service.listRestDays(draft.rosterId, admin).items.isEmpty())
        }
        // A leave conflict found after releasing the placement must roll the release back too.
        jdbc.update("INSERT INTO approved_absences(absence_id,roster_id,nurse_id,kind,starts_at,ends_at) VALUES(?,?,?,'APPROVED_LEAVE',?,?)",
            UUID.randomUUID(), draft.rosterId, nurseId, "2026-11-01T15:00:00Z", "2026-11-02T15:00:00Z")
        assertThrows(BusinessException::class.java) { service.replaceRestDays(draft.rosterId, tag(draft), listOf(rest), admin, listOf(slot.slotId)) }
        assertEquals(draft.revision, service.getRoster(draft.rosterId, admin).revision)
        assertEquals(nurseId, service.getRoster(draft.rosterId, admin).slots.single().assignment?.nurseId)
        jdbc.update("DELETE FROM approved_absences WHERE roster_id=?", draft.rosterId)
        val result = service.replaceRestDays(draft.rosterId, tag(draft), listOf(rest), admin, listOf(slot.slotId))
        assertEquals(draft.revision + 1, result.revision)
        assertEquals(listOf(rest), result.items)
        assertNull(service.getRoster(draft.rosterId, admin).slots.single().assignment)
        val current = service.getRoster(draft.rosterId, admin)
        assertThrows(BusinessException::class.java) { service.replaceRestDays(current.rosterId, tag(current), listOf(rest), admin, listOf(slot.slotId)) }
    }

    private fun clearAssignments(draft: RosterView): RosterView {
        var current = draft
        current.slots.filter { it.assignment != null }.forEach { slot ->
            service.unassign(current.rosterId, slot.slotId, tag(current), admin)
            current = service.getRoster(current.rosterId, admin)
        }
        return current
    }

    private fun newRoster(month: String, date: LocalDate, shiftTypeId: UUID): RosterView =
        newRoster(month, listOf(date), shiftTypeId)

    private fun newRoster(month: String, dates: List<LocalDate>, shiftTypeId: UUID): RosterView {
        val draft = service.createRoster(wardId, CreateRosterRequest(month), admin, UUID.randomUUID())
        service.replaceRequirements(draft.rosterId, tag(draft), ReplaceRequirementsRequest(dates.map {
            StaffingRequirement(it, shiftTypeId, 1, emptyList())
        }), admin)
        return service.getRoster(draft.rosterId, admin)
    }

    private fun waitForGeneration(job: GenerationJob): GenerationJob {
        repeat(100) {
            val current = service.getGenerationJob(job.jobId, admin)
            if (current.status !in setOf("QUEUED", "RUNNING")) return current
            Thread.sleep(50)
        }
        throw AssertionError("Generation job did not finish")
    }

    private fun assign(roster: RosterView, nurse: UUID): RosterView = service.assign(
        roster.rosterId, roster.slots.single().slotId, tag(roster), UUID.randomUUID(), AssignNurseRequest(nurse), admin,
    )

    private fun acknowledgeAll(rosterId: UUID) = service.confirmationCheck(rosterId, admin).acknowledgeAll()

    private fun tag(roster: RosterView): String = "\"${service.etag(roster.rosterId, roster.revision)}\""

    /** SOF days only: automatic placement also puts a suggested OF on every day a nurse does not work. */
    private fun List<RosterRestDay>.sof() = filter { it.kind == RestDayKind.SOF }

}
