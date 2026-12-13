package com.nurseflow.app.feature.roster

import com.nurseflow.app.core.network.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PublishedRevisionModelTest {
    private val history = RevisionHistoryDto("w", "2026-12", listOf(PublishedRevisionDto(7, "2026-12-01T00:00:00Z", true), PublishedRevisionDto(3, "2026-11-25T00:00:00Z", false)))
    private val changes = PersonalChangesDto("w", "2026-12", "Asia/Seoul", 7, 3, emptyList())
    private inner class Fake : RevisionApi {
        var histories = history
        var result = changes
        var delayed: CompletableDeferred<PersonalChangesDto>? = null
        var fail = false
        var wardCalls = 0
        override suspend fun history(wardId: String, month: String): RevisionHistoryDto {
            if (fail) throw ApiException(403, "FORBIDDEN", "권한 없음")
            return histories
        }
        override suspend fun mine(wardId: String, month: String) = delayed?.await() ?: result
        override suspend fun ward(wardId: String, month: String): WardChangesDto { wardCalls++; error("unexpected ward read") }
    }
    private fun model(api: Fake, denied: () -> Unit = {}) = PublishedRevisionModel(api, "w", CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), denied)
    @Test fun nonconsecutiveVersionsAndPersonalPermission() {
        val api = Fake(); val model = model(api); model.load("2026-12", RosterMode.MINE, 7)
        assertEquals(3, model.state.value.content?.previousRevision); assertEquals(0, api.wardCalls)
    }
    @Test fun firstPublicationHasNoComparison() {
        val api = Fake(); api.histories = history.copy(items = history.items.take(1)); api.result = changes.copy(previousRevision = null)
        val model = model(api); model.load("2026-12", RosterMode.MINE, 7)
        assertNotNull(model.state.value.content); assertNull(model.state.value.content?.previousRevision)
    }
    @Test fun republicationAcrossReadsRequiresCalendarReload() {
        val api = Fake(); api.result = changes.copy(revision = 8)
        val model = model(api); model.load("2026-12", RosterMode.MINE, 7)
        assertTrue(model.state.value.publicationChanged); assertNull(model.state.value.content)
    }
    @Test fun leavingDropsTheInFlightNames() {
        val api = Fake(); api.delayed = CompletableDeferred()
        val model = model(api); model.load("2026-12", RosterMode.MINE, 7); model.clear(); api.delayed!!.complete(changes)
        assertNull(model.state.value.content); assertFalse(model.state.value.loading)
    }
    @Test fun accessLossClearsDataAndReportsToCalendar() {
        val api = Fake(); var denied = false; val model = model(api) { denied = true }
        model.load("2026-12", RosterMode.MINE, 7); api.fail = true; model.load("2026-12", RosterMode.MINE, 7)
        assertTrue(denied); assertNull(model.state.value.content)
    }
    @Test fun anotherWardsResponseIsNotDisplayed() {
        val api = Fake(); api.result = changes.copy(wardId = "other"); val model = model(api)
        model.load("2026-12", RosterMode.MINE, 7); assertNull(model.state.value.content); assertNotNull(model.state.value.error)
    }
    @Test fun unchangedWardAssigneesAreExcludedAndTimeChangesRemain() {
        fun s(id: String, start: String = "2026-12-01T00:00:00Z") = ChangeAssigneeDto(id, "가상 $id", "D", start, "2026-12-01T08:00:00Z")
        val rows = WardChangesDto("w", "2026-12", "Asia/Seoul", 7, 3, listOf("2026-12-01"), listOf(ShiftChangeDto("2026-12-01", "d", "D", listOf(s("same"), s("changed")), listOf(s("same"), s("changed", "2026-12-01T01:00:00Z"))))).toRows()
        assertEquals(1, rows.size); assertEquals("가상 changed", rows.single().name)
    }
}
