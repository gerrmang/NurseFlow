package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/** In-memory draft backend with fictional nurses only. */
private class FakeDraftApi(val month: String) : DraftRosterApi {
    var revision = 1
    var status = "DRAFT"
    var published = false
    val slots = mutableListOf(
        DraftSlot("s-1", "$month-01", "t-d", "D", "DAY", "$month-01T00:00:00Z", "$month-01T08:00:00Z", null, true, "UNFILLED", null),
        DraftSlot("s-2", "$month-02", "t-d", "D", "DAY", "$month-02T00:00:00Z", "$month-02T08:00:00Z", null, false, "UNFILLED", null),
    )
    val nurses = listOf(DraftNurse("n-1", "가상 간호사 하나", true, "ELIGIBLE"), DraftNurse("n-2", "가상 간호사 둘", true, "ELIGIBLE"), DraftNurse("n-3", "가상 비활성", false, "STAFF_INACTIVE"))
    val blocked = mapOf("n-2" to listOf(RuleDiagnosticDto("REST_AFTER_NIGHT", "HARD", "Night 다음 날에는 휴식이 필요합니다.")))
    var hours = listOf(HourShortfallDto("n-2", "가상 간호사 둘", 9600, 9120, 480, "BELOW_MONTHLY_TARGET", "목표보다 8시간 적어요."))
    var blocking = emptyList<RuleDiagnosticDto>()
    var job: GenerationJobDto? = null
    val jobReplays = mutableMapOf<String, GenerationJobDto>()
    val confirmReplays = mutableMapOf<String, RosterSummaryDto>()
    val writes = mutableListOf<Triple<String, String?, String?>>() // name, If-Match, Idempotency-Key
    val validated = mutableListOf<String>()
    var confirmBodies = mutableListOf<ConfirmInput>()
    /** One-shot failure injected before (or, with `afterApply`, after) the named call runs. */
    var fail: Pair<String, Exception>? = null
    var failAfterApply = false

    fun etag() = "\"roster-r-1-r$revision\""
    private fun staffing() = StaffingDto(slots.size, slots.count { it.assignment != null }, slots.count { it.assignment == null }, slots.count { it.seniorRequired && it.assignment == null })
    fun snapshot() = DraftRoster("r-1", "w1", month, status, revision, "Asia/Seoul", staffing(), slots.toList())
    private fun error(status: Int, code: String, violations: List<RuleDiagnosticDto> = emptyList()): HttpException {
        val body = ApiJson.json.encodeToString(DraftProblemDto.serializer(), DraftProblemDto(code, violations))
        return HttpException(Response.error<Any>(status, body.toResponseBody("application/problem+json".toMediaType())))
    }
    fun adminRevoked() = error(403, "WARD_ADMIN_REQUIRED")
    fun problem(status: Int, code: String) = error(status, code)
    /** A call named here waits until its deferred completes. */
    val holds = mutableMapOf<String, kotlinx.coroutines.CompletableDeferred<Unit>>()
    private suspend fun before(name: String) { holds.remove(name)?.await(); if (!failAfterApply) fail?.takeIf { it.first == name }?.let { fail = null; throw it.second } }
    private fun after(name: String) { if (failAfterApply) fail?.takeIf { it.first == name }?.let { fail = null; failAfterApply = false; throw it.second } }
    private fun stale(etag: String) { if (etag != etag()) throw error(412, "STALE_ROSTER_REVISION") }
    fun completeJob() {
        for (i in slots.indices) if (slots[i].assignment == null) slots[i] = slots[i].copy(status = "FILLED", assignment = SlotAssignmentDto("n-1", "가상 간호사 하나", false))
        revision++
        job = job!!.copy(status = "COMPLETED", progressPercent = 100, resultRosterRevision = revision, staffing = staffing(), finishedAt = "2026-11-30T00:00:10Z")
    }
    fun checkDto() = ConfirmationCheckDto("r-1", status, revision, status == "DRAFT" && blocking.isEmpty(), blocking,
        group(false), group(true), HourShortfallGroupDto(hours.size, hours.sumOf { it.shortfallMinutes }, hours))
    private fun group(senior: Boolean) = slots.filter { it.assignment == null && it.seniorRequired == senior }
        .map { UnfilledItemDto(it.slotId, it.date, it.shiftTypeId, it.shiftCode, it.teamId, if (senior) "SENIOR_UNFILLED" else "UNFILLED_SLOT", if (senior) "선임 필수 칸이 비어 있어요." else "배정되지 않은 칸이에요.") }
        .let { UnfilledGroupDto(it.size, it) }

    override suspend fun rosters(ward: String, month: String): RosterSummaries {
        before("rosters")
        val items = mutableListOf<RosterSummaryDto>()
        if (status == "DRAFT") items += RosterSummaryDto("r-1", "w1", month, "DRAFT", revision, "Asia/Seoul", staffing())
        if (published) items += RosterSummaryDto("p-1", "w1", month, "PUBLISHED", publishedRevision, "Asia/Seoul", staffing())
        return RosterSummaries(items)
    }
    override suspend fun roster(roster: String): Response<DraftRoster> {
        if (roster == "p-1") { before("published"); return Response.success(DraftRoster("p-1", "w1", month, "PUBLISHED", publishedRevision, "Asia/Seoul", staffing(), publishedSlots.toList()), Headers.headersOf("ETag", "\"roster-p-1-r$publishedRevision\"")) }
        return Response.success(snapshot(), Headers.headersOf("ETag", etag()))
    }
    var publishedRevision = 1
    var publishedSlots = listOf<DraftSlot>()
    val createKeys = mutableListOf<String>()
    /** Only a published roster: the draft was confirmed earlier and is gone. */
    fun publishOnly() {
        for (i in slots.indices) slots[i] = slots[i].copy(status = "FILLED", assignment = SlotAssignmentDto("n-1", "가상 간호사 하나", false))
        publishedSlots = slots.map { it.copy(slotId = "p-" + it.slotId) }
        publishedRevision = revision; published = true; status = "GONE"; hours = emptyList()
    }
    override suspend fun createRoster(ward: String, key: String, body: CreateRosterInput): Response<DraftRoster> {
        writes += Triple("create", null, key); createKeys += key; before("create")
        if (status == "DRAFT") { if (createKeys.count { it == key } > 1) return Response.success(snapshot(), Headers.headersOf("ETag", etag())); throw error(409, "DRAFT_EXISTS") }
        status = "DRAFT"; revision = publishedRevision + 1
        slots.clear(); slots += publishedSlots.map { it.copy(slotId = it.slotId.removePrefix("p-")) }
        after("create")
        return Response.success(snapshot(), Headers.headersOf("ETag", etag()))
    }
    override suspend fun discard(roster: String, etag: String): Response<Unit> {
        writes += Triple("discard", etag, null); before("discard"); stale(etag)
        if (status != "DRAFT") throw error(409, "NOT_DRAFT")
        status = "GONE"
        return Response.success(204, Unit)
    }
    override suspend fun eligibility(ward: String) = DraftEligibility(false, nurses)
    override suspend fun teams(ward: String) = DraftTeams(emptyList())
    val nurseTeams = nurses.associate { it.nurseId to null as String? }.toMutableMap()
    override suspend fun staff(ward: String) = Items(nurses.map { n ->
        AdminStaff(n.nurseId, n.displayName, emptyList(), true, true, AdminCareerProfile("NONE"),
            nurseTeams[n.nurseId]?.let { AdminTeam(it, it, 1) }, seniorEligible = true)
    }.filter { it.nurseId in nurseTeams })
    override suspend fun startGeneration(roster: String, etag: String, key: String, body: StartGeneration): GenerationJobDto {
        writes += Triple("start", etag, key); before("start")
        jobReplays[key]?.let { return it }
        stale(etag)
        val j = GenerationJobDto("j-1", "r-1", "QUEUED", 0, revision, createdAt = "2026-11-30T00:00:00Z")
        job = j; jobReplays[key] = j
        after("start")
        return j
    }
    override suspend fun job(job: String) = this.job ?: throw error(404, "GENERATION_JOB_NOT_FOUND")
    override suspend fun cancel(job: String, key: String): GenerationJobDto {
        writes += Triple("cancel", null, key)
        val j = this.job!!
        if (j.terminal) throw error(409, "GENERATION_NOT_CANCELLABLE")
        this.job = j.copy(status = "CANCELLED", finishedAt = "2026-11-30T00:00:05Z")
        return this.job!!
    }
    override suspend fun validate(roster: String, etag: String, body: ValidateAssignment): AssignmentValidationDto {
        before("validate"); validated += body.nurseId; stale(etag)
        val hard = blocked[body.nurseId].orEmpty()
        return AssignmentValidationDto(hard.isEmpty(), hard, emptyList(), revision)
    }
    override suspend fun assign(roster: String, slot: String, etag: String, key: String, body: AssignInput): Response<DraftRoster> {
        writes += Triple("assign", etag, key); before("assign"); stale(etag)
        blocked[body.nurseId]?.let { throw error(422, "RULE_VIOLATION", it) }
        body.moveFromSlotId?.let { from -> val j = slots.indexOfFirst { it.slotId == from }; slots[j] = slots[j].copy(status = "UNFILLED", assignment = null) }
        val i = slots.indexOfFirst { it.slotId == slot }
        if (body.clearRestDay) rests.removeAll { it.nurseId == body.nurseId && it.date == slots[i].date }
        slots[i] = slots[i].copy(status = "FILLED", assignment = SlotAssignmentDto(body.nurseId, nurses.first { it.nurseId == body.nurseId }.displayName, body.locked))
        revision++
        after("assign")
        return Response.success(snapshot(), Headers.headersOf("ETag", etag()))
    }
    var rests = mutableListOf<DraftRestDay>()
    var absences = listOf(DraftAbsence("a-1", "n-2", "APPROVED_LEAVE", "${month}-02T15:00:00Z", "${month}-03T15:00:00Z"))
    override suspend fun restDays(roster: String): Response<DraftRestDays> { before("rests"); return Response.success(DraftRestDays(rests.toList()), Headers.headersOf("ETag", etag())) }
    override suspend fun saveRestDays(roster: String, etag: String, body: DraftRestDaysInput): Response<DraftRestDays> {
        writes += Triple("saveRestDays", etag, null); before("saveRestDays"); stale(etag)
        body.unassignSlotIds.forEach { id -> val i = slots.indexOfFirst { it.slotId == id }; slots[i] = slots[i].copy(status = "UNFILLED", assignment = null) }
        rests = body.items.map { DraftRestDay(it.nurseId, it.date, it.kind) }.toMutableList()
        revision++
        return Response.success(DraftRestDays(rests.toList()), Headers.headersOf("ETag", etag()))
    }
    override suspend fun absences(roster: String) = DraftAbsences(absences)

    var blankDays = 3
    override suspend fun fillOff(roster: String, etag: String): Response<DraftRestDays> {
        writes += Triple("fillOff", etag, null); stale(etag)
        if (blankDays > 0) { blankDays = 0; revision++ }
        return Response.success(DraftRestDays(emptyList()), Headers.headersOf("ETag", etag()))
    }
    override suspend fun unassign(roster: String, slot: String, etag: String): Response<Unit> {
        writes += Triple("unassign", etag, null); stale(etag)
        val i = slots.indexOfFirst { it.slotId == slot }
        slots[i] = slots[i].copy(status = "UNFILLED", assignment = null)
        revision++
        return Response.success(Unit, Headers.headersOf("ETag", etag()))
    }
    override suspend fun precheck(roster: String) = GenerationPrecheckDto("r-1", month, revision, true,
        listOf(ReadinessItemDto("NIGHT_POLICY", "DEFAULT", false, "Night 정책 기본값을 써요.")), 22,
        listOf(SeniorCoverageDto("t-a", "가상 A팀", "NIGHT", 31, 1, 22, 31, true, listOf("MONTHLY_CAPACITY"))))
    override suspend fun confirmationCheck(roster: String): ConfirmationCheckDto { before("check"); return checkDto() }
    var ruleSlots: Map<String, List<RuleDiagnosticDto>> = emptyMap()
    var offs = mutableListOf<OffRequest>()
    override suspend fun offRequests(ward: String, month: String): OffRequestList { before("offs"); return OffRequestList(offs.filter { it.date.startsWith(month) }, "2026-11-15T15:00:00Z", 4) }
    private fun decide(id: String, status: String): OffRequest { val i = offs.indexOfFirst { it.requestId == id }; if (i < 0 || offs[i].status != "SUBMITTED") throw DraftException(409, "OFF_REQUEST_NOT_PENDING"); offs[i] = offs[i].copy(status = status, decidedAt = "2026-11-20T00:00:00Z"); return offs[i] }
    override suspend fun confirmOff(ward: String, id: String): OffRequest { before("decide"); return decide(id, "CONFIRMED") }
    override suspend fun rejectOff(ward: String, id: String): OffRequest { before("decide"); return decide(id, "REJECTED") }
    override suspend fun changes(roster: String): DraftChangesDto { before("changes"); return DraftChangesDto(roster, revision, ruleSlots.map { (id, v) -> AffectedAssignmentDto(id, v.first().affectedDate ?: "", "D", "n-1", "가상 간호사 하나", v) }) }
    override suspend fun confirm(roster: String, etag: String, key: String, body: ConfirmInput): Response<RosterSummaryDto> {
        writes += Triple("confirm", etag, key); confirmBodies += body; before("confirm")
        confirmReplays[key]?.let { return Response.success(it, Headers.headersOf("ETag", "\"roster-r-1-r${it.revision}\"")) }
        stale(etag)
        if (blocking.isNotEmpty()) throw error(422, "RULE_VIOLATION", blocking)
        val c = checkDto()
        val acks = body.acknowledgements
        if (acks.generalUnfilledSlotIds.toSet() != c.generalUnfilled.items.map { it.slotId }.toSet() || acks.seniorUnfilledSlotIds.toSet() != c.seniorUnfilled.items.map { it.slotId }.toSet() ||
            acks.hourShortfalls.map { hourKey(it.nurseId, it.shortfallMinutes) }.toSet() != hourAckIds(c).toSet()) throw error(409, "CONFIRM_ACK_MISMATCH")
        revision++; status = "PUBLISHED"; published = true; publishedRevision = revision; publishedSlots = slots.map { it.copy(slotId = "p-" + it.slotId) }
        val summary = RosterSummaryDto("r-1", "w1", month, "PUBLISHED", revision, "Asia/Seoul", staffing())
        confirmReplays[key] = summary
        after("confirm")
        return Response.success(summary, Headers.headersOf("ETag", etag()))
    }
}

class DraftReviewViewModelTest {
    private var admin = true
    private var n = 0
    private val gate = Channel<Unit>(Channel.UNLIMITED)
    private fun setup(): Pair<FakeDraftApi, DraftReviewViewModel> {
        val probe = DraftReviewState()
        val api = FakeDraftApi(probe.month)
        val model = DraftReviewViewModel(api, "w1",
            memberships = { if (admin) listOf(MembershipDto("w1", "가상 병동", listOf("WARD_ADMIN"), true)) else listOf(MembershipDto("w1", "가상 병동", listOf("WARD_MEMBER"), true)) },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), newKey = { "key-${++n}" }, pollWait = { gate.receive() })
        model.activate()
        return api to model
    }
    private val DraftReviewViewModel.s get() = state.value
    private fun DraftReviewViewModel.ackAll() { setGroup("general", true); setGroup("senior", true); setGroup("hours", true) }

    @Test fun loadsDraftWithPrecheckAndConfirmationCheck() {
        val (_, model) = setup()
        assertEquals(2, model.s.roster?.slots?.size)
        assertEquals("\"roster-r-1-r1\"", model.s.etag)
        assertEquals(listOf("s-2"), model.s.check?.generalUnfilled?.items?.map { it.slotId })
        assertEquals(listOf("s-1"), model.s.check?.seniorUnfilled?.items?.map { it.slotId })
        assertTrue(model.s.precheck!!.seniorCoverage.single().shortage)
        assertFalse(model.s.confirmReady)
    }

    @Test fun calendarDayShowsItsShortagesAndAnotherMonthsDateMovesTheMonth() {
        val (_, model) = setup()
        val month = model.s.month
        model.selectDay("$month-02")
        assertEquals("$month-02", model.s.focusDay)
        val problems = draftProblems(model.s.check, model.s.roster, model.s.affected)
        assertEquals(listOf("s-2"), dayShortages(model.s.roster, problems, "$month-02").map { it.slot.slotId })
        assertEquals("배정되지 않은 칸이에요.", dayShortages(model.s.roster, problems, "$month-02").single().reason)
        // A date of another month is not a day of this calendar; a published date to fill opens its own month.
        model.selectDay("2000-01-01"); assertEquals("$month-02", model.s.focusDay)
        model.selectSlot("s-2"); model.selectDay("$month-01"); assertNull(model.s.selectedSlotId)
        val next = java.time.YearMonth.parse(month).plusMonths(1)
        model.focusDate("$next-03")
        assertEquals(next.toString(), model.s.month); assertEquals("$next-03", model.s.focusDay)
        model.selectMonth(month); assertNull(model.s.focusDay)
    }
    @Test fun refusesNonAdminsWithoutLoadingDrafts() {
        admin = false
        val (_, model) = setup()
        assertTrue(model.s.forbidden)
        assertNull(model.s.roster)
    }

    @Test fun adminRevokedWhileSelectingSlotDropsDraftAndLeaves() {
        val (api, model) = setup()
        api.fail = "validate" to api.adminRevoked()
        model.selectSlot("s-1")
        assertTrue(model.s.forbidden)
        assertNull(model.s.roster)
        assertNull(model.s.check)
        assertTrue(model.s.nurses.isEmpty())
    }

    @Test fun adminRevokedDuringReviewChecksDoesNotShowDraft() {
        val (api, model) = setup()
        api.fail = "check" to api.adminRevoked()
        model.reload()
        assertTrue(model.s.forbidden)
        assertNull(model.s.roster)
        assertNull(model.s.check)
    }

    @Test fun conflictAnswerDoesNotCoverAccessRevokedOnTheFollowingReload() {
        val (api, model) = setup()
        model.selectSlot("s-1")
        api.fail = "assign" to api.problem(412, "STALE_ROSTER_REVISION")
        admin = false
        model.assign("n-1")
        assertTrue(model.s.forbidden)
        assertFalse(model.s.conflict)
        assertNull(model.s.roster)
        assertTrue(model.s.notice!!.contains("관리 권한"))
    }

    @Test fun confirmRefusalDoesNotCoverAccessRevokedOnTheFollowingReload() {
        val (api, model) = setup()
        model.ackAll()
        api.fail = "confirm" to api.problem(409, "CONFIRM_ACK_MISMATCH")
        admin = false
        model.confirm()
        assertTrue(model.s.forbidden)
        assertNull(model.s.roster)
        assertTrue(model.s.notice!!.contains("관리 권한"))
    }

    @Test fun onlyThePublishRequestsOwnRefusalIsAPublishFailure() {
        val (api, model) = setup()
        // An earlier generation refusal leaves an error notice, but it is not a publish failure.
        api.fail = "start" to api.problem(422, "GENERATION_PRECHECK_FAILED")
        model.startGeneration(true)
        assertTrue(model.s.error)
        model.openConfirm()
        assertNull(model.s.confirmFailure)
        // The publish request's own refusal is kept for the dialog.
        model.ackAll()
        api.fail = "confirm" to api.problem(422, "CONFIRM_BLOCKED")
        model.confirm()
        assertNotNull(model.s.confirmFailure)
        // Reopening the dialog later starts clean.
        model.openConfirm()
        assertNull(model.s.confirmFailure)
    }

    @Test fun listsCandidatesWithServerReasonsAllowedFirst() {
        val (api, model) = setup()
        model.selectSlot("s-1")
        assertEquals(listOf("n-1" to true, "n-2" to false), model.s.candidates!!.items.map { it.nurseId to it.allowed })
        assertTrue(model.s.candidates!!.items[1].hard.single().message.contains("Night 다음 날"))
        assertEquals(listOf("n-1", "n-2"), api.validated.sorted()) // ineligible nurses are not asked about
    }

    @Test fun assignsLocksAndUnassignsWithLatestEtagEachTime() {
        val (api, model) = setup()
        model.selectSlot("s-1")
        model.assign("n-1")
        assertEquals("n-1", api.slots[0].assignment?.nurseId)
        model.toggleLock()
        assertTrue(api.slots[0].assignment!!.locked)
        model.unassign()
        assertNull(api.slots[0].assignment)
        assertEquals(listOf("\"roster-r-1-r1\"", "\"roster-r-1-r2\"", "\"roster-r-1-r3\""), api.writes.map { it.second })
        assertNotNull(api.writes[0].third)
    }

    @Test fun gridCellEditsMoveStateOffAndClearThroughTheServer() {
        val (api, model) = setup()
        val day1 = "${api.month}-01"; val day2 = "${api.month}-02"
        assertEquals(emptyList<DraftRestDay>(), model.s.restDays)
        // n-2's approved leave on the 3rd (Seoul) shows as VY in the grid.
        assertEquals("VY", RosterGridModel.cell(model.s.roster!!.slots, model.s.restDays!!, RosterGridModel.leave(model.s.absences!!, "Asia/Seoul"), "n-2", "${api.month}-03"))
        // A shift: placed on an empty slot of that code, locked as a manual edit.
        model.setCell("n-1", day1, "D")
        assertEquals("n-1", api.slots[0].assignment?.nurseId); assertTrue(api.slots[0].assignment!!.locked)
        // OFF releases the shift (the slot stays unfilled) and saves an OF.
        model.setOff("n-1", day1)
        assertNull(api.slots[0].assignment)
        assertEquals(listOf(DraftRestDay("n-1", day1, "OF")), model.s.restDays)
        assertEquals(listOf("assign", "saveRestDays"), api.writes.map { it.first })
        // A shift on a stated OFF lifts it and places in a single write.
        model.setCell("n-1", day1, "D")
        assertEquals("assign", api.writes.last().first)
        assertTrue(model.s.restDays!!.isEmpty()); assertEquals("n-1", api.slots[0].assignment?.nurseId)
        // Clearing the cell releases the shift and leaves the day unassigned.
        model.setCell("n-1", day1, null)
        assertNull(api.slots[0].assignment)
        // No empty slot of that code: nothing is sent and the admin is told why.
        api.slots[1] = api.slots[1].copy(status = "FILLED", assignment = SlotAssignmentDto("n-2", "가상 간호사 둘", false)); api.revision++
        model.reload(); val before = api.writes.size
        model.setCell("n-1", day2, "D")
        assertEquals(before, api.writes.size)
        assertTrue(model.s.notice!!.contains("빈 칸이 없어요"))
    }

    @Test fun rejectedGridAssignmentKeepsRestAndRevisionWithoutAPrecedingDelete() {
        val (api, model) = setup()
        val date = "${api.month}-01"
        for (kind in listOf("OF", "SOF")) {
            api.rests = mutableListOf(DraftRestDay("n-2", date, kind)); model.reload()
            val before = api.revision; val writes = api.writes.size
            model.setCell("n-2", date, "D") // n-2 is rejected by the fake server's hard rule
            assertEquals(before, api.revision)
            assertEquals(listOf(DraftRestDay("n-2", date, kind)), model.s.restDays)
            assertEquals(listOf("assign"), api.writes.drop(writes).map { it.first })
        }
    }

    @Test fun gridUsesActualTeamEvenWhenUnassignedOrSupportingAnotherTeam() {
        val (api, model) = setup()
        val day = "${api.month}-01"
        api.slots[0] = api.slots[0].copy(teamId = "a", seniorRequired = false)
        api.slots += api.slots[0].copy(slotId = "s-b", teamId = "b")
        api.nurseTeams["n-1"] = "b"; model.reload()
        model.setCell("n-1", day, "D")
        assertNull(api.slots[0].assignment)
        assertEquals("n-1", api.slots.single { it.slotId == "s-b" }.assignment?.nurseId)
        model.setCell("n-1", day, null)
        // A previous support placement in A must not replace the actual B membership.
        api.slots[1] = api.slots[1].copy(teamId = "a", assignment = SlotAssignmentDto("n-1", "가상 간호사 하나", false), status = "FILLED")
        model.reload(); model.setCell("n-1", day, "D")
        assertEquals("n-1", api.slots.single { it.slotId == "s-b" }.assignment?.nurseId)
    }

    @Test fun knownUnassignedTeamIsNotReplacedBySupportHistoryAndMissingMembershipBlocksEditing() {
        val (api, model) = setup()
        val day = "${api.month}-01"
        api.slots[0] = api.slots[0].copy(teamId = "a", seniorRequired = false)
        api.slots += api.slots[0].copy(slotId = "s-none", teamId = null)
        api.slots[1] = api.slots[1].copy(teamId = "a", assignment = SlotAssignmentDto("n-1", "가상 간호사 하나", false), status = "FILLED")
        model.reload(); model.setCell("n-1", day, "D")
        assertEquals("n-1", api.slots.single { it.slotId == "s-none" }.assignment?.nurseId)
        model.setCell("n-1", day, null)
        api.nurseTeams.remove("n-1"); model.reload(); val before = api.writes.size
        model.setCell("n-1", day, "D")
        assertEquals(before, api.writes.size)
        assertTrue(model.s.notice!!.contains("소속 팀"))
    }

    @Test fun rejectedOffTransitionKeepsTheAssignmentWithoutAPrecedingUnassign() {
        val (api, model) = setup()
        val day = "${api.month}-01"
        model.setCell("n-1", day, "D"); val before = api.revision; val writes = api.writes.size
        api.fail = "saveRestDays" to api.problem(409, "REST_DAY_CONFLICT")
        model.setOff("n-1", day)
        assertEquals(before, api.revision)
        assertEquals("n-1", api.slots[0].assignment?.nurseId)
        assertEquals(listOf("saveRestDays"), api.writes.drop(writes).map { it.first })
    }

    @Test fun gridIsHiddenWhenRestDaysCannotBeRead() {
        val (api, model) = setup()
        api.fail = "rests" to api.problem(503, "SERVICE_UNAVAILABLE")
        model.reload()
        assertNull(model.s.restDays); assertNotNull(model.s.roster)
        model.setOff("n-1", "${api.month}-01")
        assertTrue(api.writes.isEmpty())
    }

    @Test fun fillsUndecidedDaysWithOfAndSaysWhenNothingWasLeft() {
        val (api, model) = setup()
        model.fillOff()
        assertEquals(listOf("fillOff" to "\"roster-r-1-r1\""), api.writes.map { it.first to it.second })
        assertEquals("근무도 오프도 없던 날을 모두 OF로 채웠어요.", model.s.notice)
        assertEquals("\"roster-r-1-r2\"", model.s.etag)
        model.fillOff()
        assertEquals("근무도 오프도 없는 날이 없어요.", model.s.notice)
    }

    @Test fun conflictReloadsSendsNothingAgainAndWaitsForAcknowledgement() {
        val (api, model) = setup()
        model.selectSlot("s-2")
        api.revision++ // another admin saved first
        model.assign("n-1")
        assertEquals(1, api.writes.size)
        assertTrue(model.s.conflict)
        assertEquals(2, model.s.roster?.revision)
        assertTrue(model.s.notice!!.contains("먼저 바꿨어요"))
        model.selectSlot(null); model.selectSlot("s-2")
        model.assign("n-1")
        assertEquals(1, api.writes.size)
        model.acknowledge()
        model.assign("n-1")
        assertEquals("\"roster-r-1-r2\"", api.writes.last().second)
    }

    @Test fun showsRuleViolationsOnAssign() {
        val (api, model) = setup()
        model.selectSlot("s-1")
        model.assign("n-2")
        assertTrue(model.s.violations.single().message.contains("Night 다음 날"))
        assertNull(api.slots[0].assignment)
    }

    @Test fun unknownEditResultLocksUntilAcknowledged() {
        val (api, model) = setup()
        model.selectSlot("s-1")
        api.fail = "assign" to IOException("network")
        model.assign("n-1")
        assertTrue(model.s.uncertain && model.s.locked)
        model.acknowledge()
        assertFalse(model.s.locked)
    }

    @Test fun generationLocksEditingPollsAndReloadsResult() {
        val (api, model) = setup()
        model.startGeneration(true)
        assertEquals("\"roster-r-1-r1\"", api.writes.single().second)
        assertTrue(model.s.running && model.s.locked)
        api.job = api.job!!.copy(status = "RUNNING", progressPercent = 40)
        assertTrue(gate.trySend(Unit).isSuccess)
        assertEquals(40, model.s.job?.progressPercent)
        api.completeJob()
        assertTrue(gate.trySend(Unit).isSuccess)
        assertFalse(model.s.running)
        assertEquals(2, model.s.roster?.revision)
        assertTrue(model.s.notice!!.contains("자동배치가 끝났어요"))
    }

    @Test fun reenteringScreenResumesPollingOfJobStartedBeforeLeaving() {
        val (api, model) = setup()
        model.startGeneration(true)
        model.deactivate()
        api.job = api.job!!.copy(status = "RUNNING", progressPercent = 60)
        model.activate()
        assertEquals(60, model.s.job?.progressPercent)
        assertTrue(model.s.running)
        api.completeJob()
        assertTrue(gate.trySend(Unit).isSuccess)
        assertFalse(model.s.running || model.s.locked)
        assertEquals(2, model.s.roster?.revision)
    }

    @Test fun reenteringScreenAfterJobFinishedUnlocksWithoutWaiting() {
        val (api, model) = setup()
        model.startGeneration(true)
        model.deactivate()
        api.completeJob()
        model.activate()
        assertFalse(model.s.running || model.s.locked)
        assertEquals(2, model.s.roster?.revision)
        assertTrue(model.s.notice!!.contains("자동배치가 끝났어요"))
    }

    @Test fun lostStartStaysLockedAndRecoversWithSameRequest() {
        val (api, model) = setup()
        api.fail = "start" to IOException("lost"); api.failAfterApply = true
        model.startGeneration(true)
        assertNotNull(model.s.pendingStart)
        model.acknowledge()
        assertTrue(model.s.locked)
        model.recoverGeneration()
        val (first, second) = api.writes
        assertEquals(first.second, second.second)
        assertEquals(first.third, second.third)
        assertNull(model.s.pendingStart)
        assertEquals("j-1", model.s.job?.jobId)
        assertTrue(model.s.running)
    }

    @Test fun cancelsRunningJob() {
        val (api, model) = setup()
        model.startGeneration(false)
        model.cancelGeneration()
        assertEquals("CANCELLED", api.job?.status)
        assertFalse(model.s.running)
        assertTrue(model.s.notice!!.contains("취소했어요"))
    }

    @Test fun confirmRequiresEveryAcknowledgementAndSendsServerItems() {
        val (api, model) = setup()
        model.toggleSlotAck("s-1"); model.toggleSlotAck("s-2")
        assertFalse(model.s.confirmReady)
        model.confirm()
        assertTrue(api.confirmBodies.isEmpty())
        model.toggleHourAck("n-2", 480)
        assertTrue(model.s.confirmReady)
        model.confirm()
        val body = api.confirmBodies.single().acknowledgements
        assertEquals(listOf("s-2"), body.generalUnfilledSlotIds)
        assertEquals(listOf("s-1"), body.seniorUnfilledSlotIds)
        assertEquals(listOf(HourAck("n-2", 480)), body.hourShortfalls)
        assertEquals("\"roster-r-1-r1\"", api.writes.last().second)
        assertEquals(Published(api.month, 2), model.s.published)
        assertTrue(model.s.noDraft)
    }

    @Test fun publishedStateDoesNotFollowIntoTheNextMonth() {
        val (api, model) = setup()
        model.ackAll(); model.confirm()
        assertEquals(Published(api.month, 2), model.s.published)
        assertTrue(model.s.notice.orEmpty().startsWith(draftMonthLabel(api.month)))
        model.selectMonth(moveDraftMonth(api.month, 1))
        assertNull(model.s.published)
        assertEquals(moveDraftMonth(api.month, 1), model.s.month)
    }

    @Test fun loadsTheSlotsTheServerNamesForRuleViolations() {
        val (api, model) = setup()
        val rule = RuleDiagnosticDto("REST_DAY_CONFLICT", "HARD", "연차와 겹쳐요.", "${api.month}-02")
        api.blocking = listOf(rule); api.ruleSlots = mapOf("s-2" to listOf(rule))
        model.reload()
        assertEquals(listOf("s-2"), model.s.affected?.map { it.slotId })
        assertEquals("s-2", slotForViolation(model.s.affected, rule))
    }

    @Test fun failedPreferredDaysOffAreReportedNotTreatedAsNone() {
        val (api, model) = setup()
        api.offs += OffRequest("o-1", "n-1", "${api.month}-03", "SUBMITTED", "NURSE", "2026-11-01T00:00:00Z", afterDeadline = false)
        api.fail = "offs" to IOException("lost")
        model.reload()
        // The screen tells "could not load" apart from "nothing to show" after placement too.
        assertTrue(model.s.offFailed)
        assertNull(model.s.offRequests)
        model.reload()
        assertFalse(model.s.offFailed)
        assertEquals(1, model.s.offRequests?.size)
    }

    @Test fun decidesPreferredDaysOffAndReloads() {
        val (api, model) = setup()
        api.offs += OffRequest("o-1", "n-1", "${api.month}-03", "SUBMITTED", "NURSE", "2026-11-01T00:00:00Z", afterDeadline = false)
        api.offs += OffRequest("o-2", "n-2", "${api.month}-04", "SUBMITTED", "NURSE", "2026-11-01T00:00:00Z", afterDeadline = false)
        model.reload()
        assertEquals(listOf("o-1", "o-2"), pendingOffRequests(model.s.offRequests).map { it.requestId })
        model.decideOff("o-1", confirm = true)
        model.decideOff("o-2", confirm = false)
        assertEquals(listOf("CONFIRMED", "REJECTED"), api.offs.map { it.status })
        assertTrue(pendingOffRequests(model.s.offRequests).isEmpty())
        // Deciding twice is refused by the server and explained.
        model.decideOff("o-1", confirm = true)
        assertTrue(model.s.error)
        assertNull(model.s.offBusy)
    }

    @Test fun aPreferredDayOffDecisionLocksPlacingAndTheMonthUntilTheDraftIsReadAgain() {
        val (api, model) = setup()
        api.offs += OffRequest("o-1", "n-1", "${api.month}-03", "SUBMITTED", "NURSE", "2026-11-01T00:00:00Z", afterDeadline = false)
        model.reload()
        val answer = kotlinx.coroutines.CompletableDeferred<Unit>()
        api.holds["decide"] = answer
        model.decideOff("o-1", confirm = true)
        assertTrue(model.s.locked)
        // Placing and moving month wait: the request is still undecided on the server.
        val month = model.s.month
        model.startGeneration(preserveLocked = false)
        model.selectMonth(moveDraftMonth(month, 1))
        assertTrue(api.writes.none { it.first == "start" })
        assertEquals(month, model.s.month)
        // The answer arrives and the draft is read again with it before anything unlocks.
        val reloadGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        api.holds["offs"] = reloadGate
        answer.complete(Unit)
        assertTrue(model.s.locked)
        reloadGate.complete(Unit)
        assertFalse(model.s.locked)
        assertEquals("CONFIRMED", model.s.offRequests?.single()?.status)
    }

    @Test fun aMalformedPreferredDayOffDateFailsOnlyThatList() {
        val (api, model) = setup()
        api.offs += OffRequest("o-1", "n-1", "${api.month}-3x", "SUBMITTED", "NURSE", "2026-11-01T00:00:00Z", afterDeadline = false)
        model.reload()
        assertFalse(model.s.loading)
        assertEquals(2, model.s.roster?.slots?.size)
        assertTrue(model.s.offFailed)
        assertNull(model.s.offRequests)
    }

    @Test fun aNursesLateRequestAwaitingTheAdminIsNotUnmet() {
        val (api, model) = setup()
        val placed = model.s.roster!!.let { r -> r.copy(slots = r.slots.mapIndexed { i, x -> if (i == 0) x.copy(assignment = SlotAssignmentDto("n-1", "가상 간호사 하나", false)) else x }) }
        val late = OffRequest("o-1", "n-1", "${api.month}-01", "SUBMITTED", "NURSE", "2026-11-20T00:00:00Z", afterDeadline = true)
        assertTrue(unmetOffRequests(listOf(late), placed).isEmpty())
        // An admin's own late entry and a confirmed one still count.
        assertEquals(1, unmetOffRequests(listOf(late.copy(source = "ADMIN")), placed).size)
        assertEquals(1, unmetOffRequests(listOf(late.copy(status = "CONFIRMED")), placed).size)
    }

    @Test fun blockingViolationKeepsConfirmDisabled() {
        val (api, model) = setup()
        api.blocking = listOf(RuleDiagnosticDto("REST_AFTER_NIGHT", "HARD", "Night 다음 날에는 휴식이 필요합니다."))
        model.reload()
        model.ackAll()
        assertFalse(model.s.confirmReady)
        model.confirm()
        assertTrue(api.confirmBodies.isEmpty())
    }

    @Test fun ackMismatchReloadsCheckAndClearsTicks() {
        val (api, model) = setup()
        model.ackAll()
        api.hours = listOf(api.hours.single().copy(shortfallMinutes = 960))
        model.confirm()
        assertTrue(model.s.notice!!.contains("서버 계산과 달라요"))
        assertEquals(960, model.s.check?.hourShortfalls?.items?.single()?.shortfallMinutes)
        assertTrue(model.s.ackedSlots.isEmpty() && model.s.ackedHours.isEmpty())
        assertFalse(api.published)
    }

    @Test fun unknownConfirmLocksAndRecoversWithSameRequest() {
        val (api, model) = setup()
        model.ackAll()
        api.fail = "confirm" to IOException("lost"); api.failAfterApply = true
        model.confirm()
        assertNotNull(model.s.pendingConfirm)
        assertTrue(model.s.locked)
        model.acknowledge()
        assertTrue(model.s.locked)
        model.recoverConfirm()
        val confirms = api.writes.filter { it.first == "confirm" }
        assertEquals(confirms[0].third, confirms[1].third)
        assertEquals(confirms[0].second, confirms[1].second)
        assertEquals(api.confirmBodies[0], api.confirmBodies[1])
        assertNull(model.s.pendingConfirm)
        assertEquals(2, model.s.published?.revision)
        assertFalse(model.s.locked)
    }

    @Test fun staleConfirmIsHandledAsConflict() {
        val (api, model) = setup()
        model.ackAll()
        api.revision++
        model.confirm()
        assertTrue(model.s.conflict)
        assertFalse(api.published)
        assertEquals(1, api.writes.count { it.first == "confirm" })
    }

    @Test fun keepsAcknowledgementsForItemsStillListedAfterAnEdit() {
        val (_, model) = setup()
        model.ackAll()
        model.selectSlot("s-2")
        model.assign("n-1")
        assertEquals(setOf("s-1"), model.s.ackedSlots)
        assertTrue(model.s.confirmReady)
    }

    // ── Revision of a published roster (A17 on Android) ──

    @Test fun publishedMonthOffersRevisionInsteadOfWebGuidance() {
        val (api, model) = setup()
        api.publishOnly(); model.reload()
        assertNull(model.s.roster)
        assertTrue(model.s.canRevise)
        assertEquals(1, model.s.publishedRoster?.revision)
        assertFalse(model.s.revising)
    }

    @Test fun startRevisionCopiesPublishedAndMarksNothingChanged() {
        val (api, model) = setup()
        api.publishOnly(); model.reload()
        model.startRevision()
        assertTrue(model.s.revising)
        assertEquals(2, model.s.roster?.revision)
        assertEquals(1, model.s.publishedRoster?.revision)
        assertEquals(2, model.s.publishedSlots?.size)
        assertTrue(model.s.changedSlots.isEmpty())
        assertTrue(model.s.notice!!.contains("공개본이 그대로"))
    }

    @Test fun editedSlotIsMarkedAsDifferentFromPublished() {
        val (api, model) = setup()
        api.publishOnly(); model.reload(); model.startRevision()
        model.selectSlot("s-2")
        model.unassign()
        assertEquals(setOf("s-2"), model.s.changedSlots)
        model.selectSlot("s-2")
        model.assign("n-1")
        assertTrue(model.s.changedSlots.isEmpty())
    }

    @Test fun unknownCreateResultIsRetriedWithTheSameKey() {
        val (api, model) = setup()
        api.publishOnly(); model.reload()
        api.fail = "create" to api.problem(503, "UNAVAILABLE"); api.failAfterApply = true
        model.startRevision()
        assertTrue(model.s.uncertain)
        // The draft the lost answer made is loaded; nothing is created twice.
        assertTrue(model.s.revising)
        assertEquals(1, api.createKeys.size)
    }

    @Test fun draftAlreadyMadeElsewhereIsLoadedAsConflict() {
        val (api, model) = setup()
        api.publishOnly(); model.reload()
        api.status = "DRAFT"; api.revision = 5
        model.startRevision()
        assertTrue(model.s.conflict)
        assertTrue(model.s.revising)
        assertEquals(5, model.s.roster?.revision)
    }

    @Test fun discardKeepsPublishedAndOffersRevisionAgain() {
        val (api, model) = setup()
        api.publishOnly(); model.reload(); model.startRevision()
        val etag = model.s.etag
        model.discardRevision()
        assertEquals(Triple("discard", etag, null), api.writes.last())
        assertNull(model.s.roster)
        assertTrue(model.s.canRevise)
        assertTrue(model.s.notice!!.contains("공개본 v1"))
    }

    @Test fun discardIsNotOfferedForAFirstDraft() {
        val (api, model) = setup()
        model.discardRevision()
        assertTrue(api.writes.none { it.first == "discard" })
        assertFalse(model.s.revising)
    }

    @Test fun reconfirmingARevisionPublishesANewVersion() {
        val (api, model) = setup()
        api.publishOnly(); model.reload(); model.startRevision()
        model.selectSlot("s-2"); model.unassign()
        model.ackAll()
        model.confirm()
        assertEquals(4, model.s.published?.revision)
        assertTrue(model.s.notice!!.contains("새 버전(v4)"))
        assertNull(model.s.roster)
        assertEquals(4, model.s.publishedRoster?.revision)
    }

    @Test fun unreadablePublishedCopyLeavesTheDraftEditable() {
        val (api, model) = setup()
        api.publishOnly(); model.reload(); model.startRevision()
        api.fail = "published" to api.problem(500, "INTERNAL")
        model.reload()
        assertTrue(model.s.revising)
        assertNull(model.s.publishedSlots)
        assertTrue(model.s.changedSlots.isEmpty())
    }
}
