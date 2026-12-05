package com.nurseflow.app.core.demo

import com.nurseflow.app.core.network.*
import com.nurseflow.app.core.session.MemoryTokenStore
import com.nurseflow.app.core.session.SessionManager
import com.nurseflow.app.core.session.SessionState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The app's real Retrofit clients and DTOs against the demo backend: every demo screen's reads parse. */
class DemoClientStackTest {
    private val backend = DemoBackend { File("src/main/assets/demo/demo-data.json").readText() }
    private val months = DemoRecording.parse(File("src/main/assets/demo/demo-data.json").readText())
    private val responder = DemoInterceptor(backend)
    private val base = DemoBackend.BASE_URL

    @Test fun `invitation admin loads its default active staff query`(): Unit = runBlocking {
        val session = signedIn(DemoBackend.TOKEN_ADMIN)
        val ward = ApiFactory.nurseFlowApi(base, session, responder).wards().items.single()
        val invitation = ApiFactory.invitationApi(base, session, responder)
        invitation.list(ward.wardId)
        val staff = invitation.staff(ward.wardId).items
        assertEquals(24, staff.size)
        assertTrue(staff.all { it.active })
    }

    private fun signedIn(token: String): SessionManager = runBlocking {
        SessionManager(ApiFactory.authApi(base, responder), MemoryTokenStore()).also { it.loginWithKakao(token, "demo") }
    }

    @Test fun `admin screens read and parse through the real clients`(): Unit = runBlocking {
        val session = signedIn(DemoBackend.TOKEN_ADMIN)
        assertTrue(session.state.value is SessionState.SignedIn)
        val api = ApiFactory.nurseFlowApi(base, session, responder)
        val ward = api.wards().items.single()
        assertTrue(ward.isAdmin)
        assertTrue(api.publishedWard(ward.wardId, months.thisMonth).slots.isNotEmpty())
        val draftApi = ApiFactory.draftRosterApi(base, session, responder)
        val draft = draftApi.rosters(ward.wardId, months.nextMonth).items.single()
        assertEquals("DRAFT", draft.status)
        draftApi.precheck(draft.rosterId)
        draftApi.confirmationCheck(draft.rosterId)
        draftApi.changes(draft.rosterId)
        draftApi.eligibility(ward.wardId)
        draftApi.teams(ward.wardId)
        assertTrue(draftApi.offRequests(ward.wardId, months.nextMonth).items.isNotEmpty())
        val staff = ApiFactory.staffAdminApi(base, session, responder)
        assertEquals(24, staff.staff(ward.wardId).items.size)
        staff.members(ward.wardId); staff.policy(ward.wardId)
        val schedule = ApiFactory.scheduleSettingsApi(base, session, responder)
        assertTrue(schedule.shifts(ward.wardId).isSuccessful)
        assertTrue(schedule.absences(draft.rosterId).isSuccessful)
        val holiday = ApiFactory.holidaySettingsApi(base, session, responder)
        assertTrue(holiday.calendar(ward.wardId, months.nextMonth).isSuccessful)
        assertTrue(holiday.policy(ward.wardId).isSuccessful)
        val off = ApiFactory.offRequestApi(base, session, responder)
        assertTrue(off.policy(ward.wardId).isSuccessful)
        ApiFactory.invitationApi(base, session, responder).list(ward.wardId)
        ApiFactory.revisionApi(base, session, responder).history(ward.wardId, months.thisMonth)
    }

    @Test fun `nurse screens read and parse through the real clients`(): Unit = runBlocking {
        val session = signedIn(DemoBackend.TOKEN_NURSE)
        val api = ApiFactory.nurseFlowApi(base, session, responder)
        val ward = api.wards().items.single()
        assertFalse(ward.isAdmin)
        assertTrue(api.publishedMine(ward.wardId, months.thisMonth).assignments.isNotEmpty())
        api.publishedWard(ward.wardId, months.thisMonth)
        assertTrue(ApiFactory.offRequestApi(base, session, responder).list(ward.wardId, months.nextMonth).items.isNotEmpty())
        ApiFactory.revisionApi(base, session, responder).mine(ward.wardId, months.thisMonth)
    }
}
