package com.nurseflow.app.feature.draft

import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Headers
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.time.YearMonth

class DraftRosterViewModelTest {
    private fun obj(value: String) = Json.parseToJsonElement(value).jsonObject
    private inner class DraftApi : DraftRosterApi {
        var revision = 1
        var reads = 0
        var writes = 0
        var confirms = 0
        var published = false
        var lostConfirm = false
        var stale = false
        var hard = false
        var badWard = false
        var assigned: String? = null
        var assignmentInput: JsonObject? = null
        var confirmInput: JsonObject? = null
        var confirmTag: String? = null
        var confirmKey: String? = null
        var gate: CompletableDeferred<Unit>? = null
        var jobStatus = "RUNNING"
        val tags = mutableListOf<String?>()
        private fun roster() = obj("""{"rosterId":"r1","wardId":"${if (badWard) "other-ward" else "w1"}","month":"2026-12","status":"DRAFT","revision":$revision,"timeZone":"Asia/Seoul","staffing":{"required":1,"assigned":${if (assigned != null) 1 else 0},"unfilled":${if (assigned != null) 0 else 1},"seniorUnfilled":0,"hardRuleViolations":0},"slots":[{"slotId":"s1","date":"2026-12-01","shiftCode":"D","shiftTypeId":"d1","shiftKind":"DAY","status":"${if (assigned != null) "FILLED" else "UNFILLED"}","assignment":${assigned?.let { "{\"nurseId\":\"$it\",\"displayName\":\"가상 간호사\",\"locked\":false}" } ?: "null"}}],"diagnostics":[]}""")
        private fun tag() = "\"roster-r1-r$revision\""
        private fun response(value: JsonObject, tag: String = tag()) = Response.success(value, Headers.headersOf("ETag", tag))
        override suspend fun read(path: String): Response<JsonObject> {
            reads++
            return when {
                path.contains("/rosters?month=") -> response(buildJsonObject { put("items", JsonArray(if (published) emptyList() else listOf(roster()))) })
                path.endsWith("/setup-readiness") -> response(obj("""{"ready":true,"completedCount":1,"totalCount":1,"items":[]}"""))
                path.endsWith("/roster-eligibility") -> response(obj("""{"items":[{"nurseId":"n1","displayName":"가상 하나","eligible":true},{"nurseId":"n2","displayName":"가상 둘","eligible":true}]}"""))
                path.endsWith("/teams") -> response(obj("""{"items":[]}"""))
                path.endsWith("/generation-precheck") -> response(obj("""{"rosterId":"r1","revision":$revision,"ready":true,"items":[]}"""))
                path.endsWith("/confirmation-check") -> response(obj("""{"rosterId":"r1","status":"DRAFT","revision":$revision,"confirmable":${!hard},"blockingViolations":${if (hard) "[{\"code\":\"REST_AFTER_NIGHT\",\"severity\":\"HARD\",\"message\":\"휴식 필요\"}]" else "[]"},"generalUnfilled":{"count":1,"items":[{"slotId":"s1","date":"2026-12-01","shiftCode":"D","message":"미충원"}]},"seniorUnfilled":{"count":0,"items":[]},"hourShortfalls":{"count":1,"items":[{"nurseId":"n2","displayName":"가상 둘","shortfallMinutes":480}]}}"""))
                path.endsWith("/hour-diagnostics") || path.endsWith("/night-diagnostics") -> response(obj("""{"rosterId":"r1","revision":$revision,"items":[]}"""))
                path.endsWith("/r1") -> response(roster())
                path.endsWith("/generation-jobs/j1") -> { jobStatus = "COMPLETED"; revision++; response(obj("""{"jobId":"j1","rosterId":"r1","sourceRosterRevision":1,"status":"$jobStatus"}""")) }
                else -> error("unexpected read $path")
            }
        }
        override suspend fun post(path: String, tag: String?, key: String, input: JsonObject): Response<JsonObject> {
            if (path.endsWith("/assignments/validate")) return response(obj("""{"allowed":${input.textField("nurseId") == "n1"},"hardViolations":[],"softWarnings":[],"rosterRevision":$revision}"""))
            writes++; tags.add(tag)
            if (stale) throw ApiException(412, "STALE_ROSTER_REVISION", "초안 변경")
            if (path.endsWith("/generation-jobs")) return response(obj("""{"jobId":"j1","rosterId":"r1","sourceRosterRevision":1,"status":"$jobStatus"}"""))
            if (path.endsWith("/confirm")) {
                confirms++
                if (confirmInput == null) { confirmInput = input; confirmTag = tag; confirmKey = key }
                else { assertEquals(confirmInput, input); assertEquals(confirmTag, tag); assertEquals(confirmKey, key) }
                gate?.await()
                published = true
                if (lostConfirm && confirms == 1) throw ApiException(0, "NETWORK", "응답 유실")
                return response(obj("""{"rosterId":"r1","wardId":"w1","month":"2026-12","status":"PUBLISHED","revision":2}"""))
            }
            return response(roster())
        }
        override suspend fun put(path: String, tag: String, key: String, input: JsonObject): Response<JsonObject> {
            writes++; tags.add(tag); assignmentInput = input; if (stale) throw ApiException(412, "STALE_ROSTER_REVISION", "초안 변경")
            assigned = input.textField("nurseId"); revision++; return response(roster())
        }
        override suspend fun remove(path: String, tag: String): Response<Unit> { writes++; tags.add(tag); assigned = null; revision++; return Response.success<Unit>(204, null) }
        override suspend fun cancel(path: String, key: String) = error("unused")
    }
    private var admin = true
    private var valid = true
    private val memberships = object : NurseFlowApi {
        override suspend fun me() = error("unused")
        override suspend fun wards() = Items(listOf(MembershipDto("w1", "가상 병동", listOf(if (admin) "WARD_ADMIN" else "WARD_MEMBER"), true)))
        override suspend fun publishedWard(wardId: String, month: String) = error("unused")
        override suspend fun publishedMine(wardId: String, month: String) = error("unused")
    }
    private fun model(api: DraftApi) = DraftRosterViewModel(api, memberships, "w1", { valid }, {}, YearMonth.of(2026, 12), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), pollMillis = 5)
    private fun acknowledge(model: DraftRosterViewModel) { model.toggleSlot("s1"); model.toggleHour("n2:480") }
    @Test fun nurseCannotReadOrWriteAdministratorDraft() {
        admin = false; val api = DraftApi(); val model = model(api); model.activate(); model.createDraft()
        assertTrue(model.state.value.denied); assertEquals(0, api.reads); assertEquals(0, api.writes)
    }
    @Test fun everyAcknowledgementIsRequiredBeforePublishingExactServerItems() {
        val api = DraftApi(); val model = model(api); model.activate()
        model.confirm(); assertEquals(0, api.writes)
        model.toggleSlot("s1"); assertFalse(model.confirmReady)
        model.toggleHour("n2:480"); assertTrue(model.confirmReady)
        model.confirm(); assertTrue(api.published); assertEquals("\"roster-r1-r1\"", api.confirmTag)
        val ack = api.confirmInput!!["acknowledgements"]!!.jsonObject
        assertEquals(listOf("s1"), ack["generalUnfilledSlotIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(480, ack["hourShortfalls"]!!.jsonArray.single().jsonObject.intField("shortfallMinutes"))
    }
    @Test fun hardViolationCannotBeAcknowledgedAway() {
        val api = DraftApi().apply { hard = true }; val model = model(api); model.activate(); acknowledge(model); model.confirm()
        assertFalse(model.confirmReady); assertEquals(0, api.writes)
    }
    @Test fun lostConfirmationKeepsExactReplayEvenWhenReloadHasNoDraft() {
        val api = DraftApi().apply { lostConfirm = true }; val model = model(api); model.activate(); acknowledge(model); model.confirm()
        assertNotNull(model.state.value.pending); assertTrue(model.state.value.uncertain)
        model.month(YearMonth.of(2027, 1)); assertEquals(YearMonth.of(2026, 12), model.state.value.month)
        model.reload(); assertNull(model.state.value.roster); assertNotNull(model.state.value.pending)
        model.recover(); assertEquals(2, api.confirms); assertNull(model.state.value.pending); assertNotNull(model.state.value.published)
    }
    @Test fun staleRevisionDoesNotReplayOrOverwrite() {
        val api = DraftApi(); val model = model(api); model.activate(); acknowledge(model); api.stale = true; model.confirm()
        assertEquals(1, api.writes); assertFalse(api.published); assertTrue(model.state.value.conflict); assertNull(model.state.value.pending)
        model.confirm(); assertEquals(1, api.writes)
    }
    @Test fun serverValidationControlsCandidateAssignmentAndRevision() {
        val api = DraftApi(); val model = model(api); model.activate(); model.selectSlot("s1")
        model.assign("n2"); assertEquals(0, api.writes)
        model.assign("n1"); assertEquals(1, api.writes); assertEquals("n1", api.assigned); assertEquals("\"roster-r1-r1\"", api.tags.single())
    }
    @Test fun replacedSessionCannotSendAConfirmation() {
        val api = DraftApi(); val model = model(api); model.activate(); acknowledge(model); valid = false; model.confirm()
        assertEquals(0, api.writes)
    }
    @Test fun togglesOnlyTheCurrentAssignmentWithItsRevisionAndRejectsReplacedSession() {
        val api = DraftApi().apply { assigned = "n1" }; val model = model(api); model.activate(); model.selectSlot("s1")
        model.toggleLock()
        assertEquals("n1", api.assignmentInput?.textField("nurseId"))
        assertEquals(true, api.assignmentInput?.boolField("locked"))
        assertEquals("\"roster-r1-r1\"", api.tags.single())
        valid = false; model.toggleLock(); assertEquals(1, api.writes)
    }
    @Test fun rosterForAnotherWardNeverBecomesEditable() {
        val api = DraftApi().apply { badWard = true }; val model = model(api); model.activate()
        assertNull(model.state.value.roster); assertFalse(model.confirmReady)
    }
    @Test fun generationLocksEditingAndReloadsAfterTerminalJob() = runBlocking {
        val api = DraftApi(); val model = model(api); model.activate(); model.start(true)
        assertTrue(model.state.value.running); assertFalse(model.state.value.editable)
        model.assign("n1"); assertEquals(1, api.writes)
        withTimeout(2000) { while (model.state.value.running || model.state.value.loading || model.state.value.roster?.intField("revision") != 2) delay(5) }
        assertEquals("COMPLETED", model.state.value.job?.textField("status"))
        assertEquals(2, model.state.value.roster?.intField("revision"))
        assertTrue(model.state.value.editable)
        model.deactivate()
    }
}
